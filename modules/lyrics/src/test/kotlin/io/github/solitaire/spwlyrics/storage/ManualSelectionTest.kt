package io.github.solitaire.spwlyrics.storage

import io.github.solitaire.spwlyrics.domain.LyricLine
import io.github.solitaire.spwlyrics.domain.LyricsDocument
import io.github.solitaire.spwlyrics.domain.LyricsFormat
import io.github.solitaire.spwlyrics.domain.LyricsSource
import io.github.solitaire.spwlyrics.domain.TrackQuery
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertFailsWith
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ManualSelectionTest {
    private val query = TrackQuery("QA", listOf("Test"), "Fixture", path = "QA.flac")
    private val saved = TrackQuery("", emptyList(), "", path = query.path)
    private val choice = ManualOverride(local = true)
    private val value = CachedLyrics(LyricsDocument(LyricsSource.LOCAL, LyricsFormat.LRC,
        listOf(LyricLine(1000, 2000, "A"))), savedAtEpochMs = System.currentTimeMillis())

    @Test fun protectsUnreadableAndFutureOverrides(@TempDir root: Path) {
        val legacy = Files.writeString(root.resolve("override-previous.json"), "original")
        val layout = ReadableCacheLayout(root)
        val path = layout.override(query)
        val cache = FileLyricsCache(root)
        for (content in listOf("{", """{"local":true,"modelVersion":999}""")) {
            Files.writeString(path, content)
            assertFailsWith<IOException> { cache.putOverride(query, choice) }
            assertFailsWith<IOException> { cache.removeOverride(query) }
            check(Files.readString(path) == content)
        }
        check(Files.readString(legacy) == "original")
    }

    @Test fun preflightsBothSelectionsBeforeWriting(@TempDir root: Path) {
        val cache = FileLyricsCache(root)
        val layout = ReadableCacheLayout(root)
        cache.putOverride(query, choice)
        val first = Files.readString(layout.override(query))
        val second = Files.writeString(layout.override(saved), "broken")
        assertFailsWith<IOException> { cache.replaceSelection(query, null) }
        check(Files.readString(layout.override(query)) == first && Files.readString(second) == "broken")
        check(cache.getOverride(query) == choice)
    }

    @Test fun rollsBackBothFilesAndDoesNotPublishAFailedWrite(@TempDir root: Path) {
        val cache = FileLyricsCache(root)
        val layout = ReadableCacheLayout(root)
        cache.putOverride(query, choice)
        cache.selectSavedLyrics(query)
        val before = listOf(layout.override(query), layout.override(saved)).associateWith { Files.readString(it) }
        val blocked = Files.createDirectory(layout.lyrics(query))
        Files.writeString(blocked.resolve("block"), "content")
        assertFailsWith<IOException> { cache.replaceSelection(query, ManualOverride(local = false), value) }
        check(before.all { (path, text) -> Files.readString(path) == text })
        check(cache.getSelection(query)?.embedded == true && cache.getLyrics(query) == null)
        Files.walk(root).use { paths -> check(paths.noneMatch { it.toString().endsWith(".tmp") }) }
    }

    @Test fun persistsTheNewSelectionAndClearsTheSavedFileLock(@TempDir root: Path) {
        val cache = FileLyricsCache(root)
        cache.selectSavedLyrics(query)
        cache.replaceSelection(query, choice, value)
        check(cache.getSelection(query) == choice && cache.getLyrics(query) == value)
        check(FileLyricsCache(root).getSelection(query) == choice)
        cache.replaceSelection(query, null)
        check(cache.getSelection(query) == null && cache.getLyrics(query) == null)
        check(FileLyricsCache(root).getSelection(query) == null)
    }
}
