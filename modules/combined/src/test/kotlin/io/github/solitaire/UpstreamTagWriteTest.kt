package io.github.solitaire

import io.github.solitaire.spwlyrics.integration.BassChannelInfo
import io.github.solitaire.spwlyrics.storage.AudioTagFileCommit
import io.github.univers629.spwtagworkbench.backend.audio.Spectrogram
import io.github.univers629.spwtagworkbench.backend.model.TagField
import io.github.univers629.spwtagworkbench.backend.model.TagPatch
import io.github.univers629.spwtagworkbench.backend.model.Track
import io.github.univers629.spwtagworkbench.backend.read.Id3v2
import io.github.univers629.spwtagworkbench.backend.write.AudioTagWriter
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import kotlin.test.assertFailsWith

class UpstreamTagWriteTest {
    @Test fun hostChannelLayout() {
        // SPW 1.20 x64 writes seven DWORDs and one aligned filename pointer.
        check(BassChannelInfo().size() == 40)
        check(Spectrogram.BassChannelInfo().size() == 40)
    }

    @Test fun openingForWriteNeverCreatesOrTruncates(@TempDir dir: Path) {
        val target = dir.resolve("sample.aac")
        assertFailsWith<IllegalStateException> { AudioTagFileCommit.openForWrite(target).close() }
        check(!Files.exists(target))
        val original = byteArrayOf(1, 2, 3)
        Files.write(target, original)
        AudioTagFileCommit.openForWrite(target).close()
        check(Files.readAllBytes(target).contentEquals(original))
        assertFailsWith<IOException> { AudioTagWriter.replaceFile(dir.resolve("missing.tmp"), target) }
        check(Files.readAllBytes(target).contentEquals(original))
    }

    @Test fun truncatedAndUnsupportedTagsAreNeverRewritten(@TempDir dir: Path) {
        val target = dir.resolve("broken.aac")
        for (major in listOf(2, 4)) {
            val length = if (major == 2) 1 else 1000
            val bytes = "ID3".toByteArray() + byteArrayOf(major.toByte(), 0, 0) +
                Id3v2.syncsafeBytes(length) + ByteArray(32)
            Files.write(target, bytes)
            val result = AudioTagWriter.write(Track("test", target.toString()),
                TagPatch().set(TagField.Title, "after"), refreshHost = false)
            check(!result.ok)
            check(Files.readAllBytes(target).contentEquals(bytes))
        }
    }

    @Test fun lockedOriginalSurvivesReplaceFailure(@TempDir dir: Path) {
        val target = Files.write(dir.resolve("locked.aac"), byteArrayOf(1, 2))
        val stage = Files.write(dir.resolve("ready.tmp"), byteArrayOf(3, 4))
        java.nio.channels.FileChannel.open(target, java.nio.file.StandardOpenOption.READ,
            com.sun.nio.file.ExtendedOpenOption.NOSHARE_DELETE).use {
            assertFailsWith<IOException> { AudioTagWriter.replaceFile(stage, target) }
        }
        check(Files.readAllBytes(target).contentEquals(byteArrayOf(1, 2)))
        check(Files.readAllBytes(stage).contentEquals(byteArrayOf(3, 4)))
    }

    @Test fun rewriteAacPreservesFramesCommentsAndAudio(@TempDir dir: Path) {
        val target = dir.resolve("sample.aac")
        val priv = "PRIV".toByteArray() + byteArrayOf(0,0,0,4,0,0,65,0,42,43)
        val tag = Id3v2.build(4, mapOf("TIT2" to "before"), comment = "plain",
            comments = listOf(Id3v2.Comment("eng", "iTunSMPB", "keep this")),
            rawFrames = listOf(Id3v2.RawFrame("PRIV", priv, 4, 0)))
        val audio = byteArrayOf(-1, -15, 80, -128, 1, 127, -4) + ByteArray(1_100_000) { it.toByte() }
        Files.write(target, tag + audio)
        val result = AudioTagWriter.write(Track("test", target.toString()),
            TagPatch().set(TagField.Title, "after"), refreshHost = false)
        check(result.ok) { result.message }
        val saved = checkNotNull(Id3v2.read(target.toFile()))
        check(saved.fields["TIT2"] == "after")
        check(saved.rawFrames.single().bytes.contentEquals(priv))
        check(saved.comments.any { it.description == "iTunSMPB" && it.text == "keep this" })
        check(saved.comments.any { it.description.isEmpty() && it.text == "plain" })
        val data = Files.readAllBytes(target)
        check(data.copyOfRange(saved.totalSize, data.size).contentEquals(audio))
    }
}
