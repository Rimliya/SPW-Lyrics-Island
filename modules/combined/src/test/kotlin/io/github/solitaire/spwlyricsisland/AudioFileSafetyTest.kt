package io.github.solitaire.spwlyricsisland

import io.github.solitaire.spwlyrics.domain.AudioMetadataField
import io.github.solitaire.spwlyrics.integration.LocalTtmlLyricsLoader
import io.github.solitaire.spwlyrics.storage.AudioTagFileCommit
import io.github.solitaire.spwlyrics.storage.AudioTagRollbackFailure
import io.github.solitaire.spwlyrics.storage.FileAudioMetadataStore
import io.github.solitaire.spwlyricsisland.audio.AudioFileTransactions
import io.github.univers629.spwtagworkbench.backend.audio.ReplayGainScanner
import io.github.univers629.spwtagworkbench.backend.audio.Spectrogram
import io.github.univers629.spwtagworkbench.backend.model.TagField
import io.github.univers629.spwtagworkbench.backend.model.TagPatch
import io.github.univers629.spwtagworkbench.backend.model.Track
import io.github.univers629.spwtagworkbench.backend.write.AudioTagWriter
import io.github.univers629.spwtagworkbench.data.Drafts
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.wav.WavTag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class AudioFileSafetyTest {
    private fun wave(dir: Path): Path {
        fun int(n: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(n).array()
        fun chunk(id: String, data: ByteArray) = id.toByteArray() + int(data.size) + data + ByteArray(data.size % 2)
        val format = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(1).putShort(1).putInt(16_000).putInt(32_000).putShort(2).putShort(16).array()
        val info = "INFO".toByteArray() + chunk("INAM", "OldTitle\u0000".toByteArray()) +
            chunk("IART", "OldArtist\u0000".toByteArray()) + chunk("ZZZZ", "private\u0000".toByteArray())
        val wave = "WAVE".toByteArray() + chunk("fmt ", format) + chunk("data", ByteArray(32_000)) + chunk("LIST", info)
        return Files.write(dir.resolve("sample.wav"), chunk("RIFF", wave))
    }

    private fun save(file: Path, field: TagField, text: String) =
        AudioTagWriter.write(Track("", file.toString()), TagPatch.single(field, text), refreshHost = false)

    @Test fun concurrentDisjointEditsReadTheLatestFile(@TempDir dir: Path) {
        val file = wave(dir)
        val gate = CountDownLatch(1)
        Executors.newFixedThreadPool(2).use { pool ->
            val calls = listOf(TagField.Title to "Edited", TagField.Artist to "Singer").map { (field, value) ->
                pool.submit<Boolean> {
                    gate.await(5, TimeUnit.SECONDS)
                    save(file, field, value).ok
                }
            }
            gate.countDown()
            calls.forEach { assertTrue(it.get(10, TimeUnit.SECONDS)) }
        }
        val tag = AudioFileIO.read(file.toFile()).tag as WavTag
        for ((key, expected) in listOf(FieldKey.TITLE to "Edited", FieldKey.ARTIST to "Singer")) {
            assertEquals(expected, tag.infoTag.getFirst(key))
            assertEquals(expected, tag.getID3Tag().getFirst(key))
        }
        assertTrue("private" in Files.readAllBytes(file).toString(Charsets.ISO_8859_1))
    }

    @Test fun disallowCompetingChangesToOneFieldAndHardLinkSplits(@TempDir dir: Path) {
        val path = wave(dir)
        val data = Files.readAllBytes(path)
        AudioFileTransactions.edit(path, setOf("TITLE")) { _, _ ->
            val alias = dir.resolve(".").resolve("sample.wav")
            assertFalse(save(alias, TagField.Title, "conflict").ok)
        }
        val link = Files.createLink(dir.resolve("linked.wav"), path)
        assertFalse(save(link, TagField.Artist, "other").ok)
        assertTrue(Files.isSameFile(path, link))
        assertTrue(data.contentEquals(Files.readAllBytes(link)))
    }

    @Test fun sameSizeAndTimeCannotOverwriteNewLyrics(@TempDir dir: Path) {
        val path = wave(dir)
        val store = FileAudioMetadataStore()
        val first = store.read(path)
        val before = store.save(first, first.metadata.copy(lyrics = "[00:00.00]Old")).snapshot
        val cache = LocalTtmlLyricsLoader()
        assertEquals("Old", cache.loadEmbedded(path.toString())?.lines?.first()?.text)
        assertTrue(save(path, TagField.Lyrics, "[00:00.00]New").ok)
        Files.setLastModifiedTime(path, before.revision.modified)
        assertEquals("New", cache.loadEmbedded(path.toString())?.lines?.first()?.text)
        assertEquals("New", cache.loadReference(path.toString())?.lines?.first()?.text)
        assertFailsWith<IllegalStateException> {
            store.save(before, before.metadata.copy(lyrics = "[00:00.00]stale"))
        }
        assertEquals("[00:00.00]New", store.read(path).metadata.lyrics)
        assertEquals("OldTitle", store.read(path).metadata[AudioMetadataField.TITLE])
        Files.list(dir).use { assertEquals(1L, it.count()) }
    }

    @Test fun failedVerificationRestoresTheCompleteFile(@TempDir dir: Path) {
        val target = wave(dir)
        val data = Files.readAllBytes(target)
        val backup = Files.copy(target, dir.resolve("recovery.wav"))
        val stage = Files.writeString(dir.resolve("stage.wav"), "staged")
        var verified = false
        assertFailsWith<IllegalStateException> {
            AudioTagFileCommit.commit(stage, target, backup, {}) {
                verified = Files.readString(target) == "staged"
                error("expected verification failure")
            }
        }
        assertTrue(verified)
        assertTrue(data.contentEquals(Files.readAllBytes(target)))
    }

    @Test fun neverRollBackOverAnExternalReplacement(@TempDir dir: Path) {
        val target = wave(dir)
        val data = Files.readAllBytes(target)
        val backup = Files.copy(target, dir.resolve("recovery.wav"))
        val stage = Files.writeString(dir.resolve("stage.wav"), "staged")
        val external = Files.writeString(dir.resolve("another.wav"), "latest edit")
        assertFailsWith<AudioTagRollbackFailure> {
            AudioTagFileCommit.commit(stage, target, backup, {}) {
                Files.move(external, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                error("unexpected external change during verification")
            }
        }
        assertEquals("latest edit", Files.readString(target))
        assertTrue(data.contentEquals(Files.readAllBytes(backup)))
    }

    @Test fun failedRevisionCheckDoesNotChangeTheNewFilesAttributes(@TempDir dir: Path) {
        if ("dos" !in dir.fileSystem.supportedFileAttributeViews()) return
        val target = wave(dir)
        val expected = AudioFileTransactions.stamp(target)
        val stage = Files.writeString(dir.resolve("stage.wav"), "staged")
        Files.writeString(target, "external")
        assertFailsWith<IllegalStateException> {
            AudioTagWriter.replaceVerified(stage, target, expected, readOnly = true)
        }
        assertEquals(false, Files.getAttribute(target, "dos:readonly"))
        assertEquals("external", Files.readString(target))
    }

    @Test fun rejectNonFiniteMeasurementsAndManualPatches(@TempDir dir: Path) {
        val path = wave(dir)
        val data = Files.readAllBytes(path)
        for (invalid in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            assertFalse(ReplayGainScanner.TrackScan("test", invalid, -1.0, .5, -6.0).ok)
            assertFalse(ReplayGainScanner.TrackScan("test", -17.0, invalid, .5, -6.0).ok)
            assertFalse(ReplayGainScanner.TrackScan("test", -17.0, -1.0, invalid, -6.0).ok)
            assertEquals("", ReplayGainScanner.formatGain(invalid))
            assertEquals("", ReplayGainScanner.formatPeak(invalid))
            assertFalse(save(path, TagField.ReplayGainTrackGain, "$invalid dB").ok)
        }
        assertTrue(data.contentEquals(Files.readAllBytes(path)))
    }

    @Test fun cancelledSpectrumCannotBeRevivedByStartingAnotherRequest() {
        val old = Spectrogram.begin()
        assertTrue(old.active())
        Spectrogram.cancel()
        val next = Spectrogram.begin()
        try {
            assertFalse(old.active())
            assertTrue(next.active())
            val newest = Spectrogram.begin()
            assertFalse(next.active())
            assertTrue(newest.active())
        } finally {
            Spectrogram.cancel()
        }
    }

    @Test fun workbenchChecksOnlyEditedFieldsAgainstTheOriginalTags(@TempDir dir: Path) {
        val path = wave(dir)
        val track = Track("draft", path.toString(), title = "OldTitle", artist = "OldArtist")
        assertTrue(save(path, TagField.Title, "Winner").ok)
        fun edit(field: TagField, text: String) =
            AudioTagWriter.writeDraft(track, TagPatch.single(field, text), null, emptyMap(), track)
        val conflict = edit(TagField.Title, "stale")
        assertFalse(conflict.ok)
        assertTrue("Winner" in conflict.message)
        assertTrue(edit(TagField.Artist, "new artist").ok)
        val saved = FileAudioMetadataStore().read(path)
        assertEquals("Winner", saved.metadata[AudioMetadataField.TITLE])
        assertEquals("new artist", saved.metadata[AudioMetadataField.ARTIST])
    }

    @Test fun acknowledgeOnlyTheSavedDraftVersion() {
        val key = "isolated-draft"
        try {
            Drafts.stageField(key, TagField.Title, "A")
            Drafts.stageLyrics(key, "first")
            Drafts.stageArtistCover(key, byteArrayOf(4, 5), 0)
            val written = assertNotNull(Drafts.beginSave()).getValue(key)
            assertEquals(null, Drafts.beginSave())
            Drafts.stageField(key, TagField.Title, "B")
            Drafts.stageField(key, TagField.Artist, "pending")
            Drafts.stageArtistCover(key, byteArrayOf(7, 8), 0)
            Drafts.markSaved(key, written, null)
            val pending = assertNotNull(Drafts.draftFor(key))
            assertEquals("B", pending.fields[TagField.Title])
            assertEquals("pending", pending.fields[TagField.Artist])
            assertEquals(null, pending.lyrics)
            assertTrue(pending.artistCovers.getValue(0).readBytes().contentEquals(byteArrayOf(7, 8)))
        } finally {
            Drafts.endSave()
            Drafts.unstage(key)
        }
    }
}
