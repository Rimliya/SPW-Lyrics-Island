// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.host

import com.xuncorp.spw.workshop.api.PlaybackExtensionPoint
import io.github.solitaire.spwisland.core.LyricLine
import io.github.solitaire.spwisland.core.PlaybackStatus
import io.github.solitaire.spwisland.core.Track
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Test

class HostDocumentReplayTest {
    private val xml = """<tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
        <body><div><p begin="6s" end="8s"><span begin="6s" end="7s">QA </span><span begin="7s" end="8s">2</span>
        <span ttm:role="x-translation" xml:lang="zh-Hant">繁體2</span>
        <span ttm:role="x-translation" xml:lang="zh-Hans">简体测试2</span>
        <span ttm:role="x-translation" xml:lang="en">other2</span></p></div></body></tt>"""
    private val first = Track("One", "Fixture", "one.flac")
    private val next = first.copy(title = "Two", path = "two.flac")

    // The bridge buffers the latest callbacks until attach. Observe that buffer without a real window.
    private fun PlaybackCallbackBridge.buffer(name: String): Any? =
        javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this)

    @Test fun independentPlaybackExtensionsReplayTheSameTranslationAndTiming() {
        val bridge = IslandPlugin.playback
        val item = PlaybackExtensionPoint.MediaItem(title = first.title, artist = first.artist,
            album = "Fixture", albumArtist = first.artist, path = first.path)
        val row = PlaybackExtensionPoint.LyricsLine(6000, 15000, emptyList(), "QA 2", "繁體2\n简体测试2\nother2")
        val loader = IslandPlaybackExtension()
        try {
            loader.onBeforeLoadLyrics(item)
            check(loader.loadWithTimingHints(item) { xml } == xml)
            loader.onLyricsLinesUpdated(listOf(row))
            repeat(2) {
                IslandPlaybackExtension().onLyricsLinesUpdated(listOf(row))
                IslandPlaybackExtension().onLyricsLineUpdated(row)
                val snapshot = (bridge.buffer("lyrics") as List<*>).single() as LyricLine
                check(snapshot.translation == "简体测试2" && snapshot.endMs == 8000L)
                check(snapshot.timedWords.size == 2 && bridge.buffer("line") == snapshot)
            }
            // The host can reload plain LRC on the same track or clear the current document.
            loader.onBeforeLoadLyrics(item)
            check(loader.loadWithTimingHints(item) { null } == null)
            IslandPlaybackExtension().onLyricsLinesUpdated(listOf(row))
            val plain = (bridge.buffer("lyrics") as List<*>).single() as LyricLine
            check(plain.endMs == 15000L && !plain.hasTtmlEnd && plain.translation == row.pureSubText)
            IslandPlaybackExtension().onLyricsLinesUpdated(emptyList())
            check((bridge.buffer("lyrics") as List<*>).isEmpty())
        } finally {
            loader.onStateChanged(PlaybackExtensionPoint.State.Idle)
        }
    }

    @Test fun aDelayedLoadCannotReplaceANewerTrackOrItsMatchingRows() {
        val bridge = PlaybackCallbackBridge()
        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val worker = Executors.newSingleThreadExecutor()
        try {
            bridge.trackChanged(first)
            val result = worker.submit<String?> {
                bridge.loadWithTimingHints(first) {
                    started.countDown()
                    check(resume.await(5, TimeUnit.SECONDS))
                    xml
                }
            }
            check(started.await(5, TimeUnit.SECONDS))
            val stale = bridge.lyricSource
            bridge.trackChanged(next)
            val replacement = xml.replace("简体测试2", "新文档")
            check(bridge.loadWithTimingHints(next) { replacement } == replacement)
            val active = bridge.lyricSource
            val line = LyricLine(6000, 9000, "QA 2", null, emptyList())
            bridge.lyricsChanged(listOf(line), active)
            bridge.lineChanged(line, active)
            resume.countDown()
            check(result.get(5, TimeUnit.SECONDS) == null)
            check(bridge.loadWithTimingHints(first) { error("stale source was read") } == null)
            bridge.lyricsChanged(emptyList(), stale)
            bridge.lineChanged(line.copy(text = "stale"), stale)
            check(bridge.buffer("lyrics") == listOf(line) && bridge.buffer("line") == line)
            check(bridge.lyricSource === active && active.hints?.refine(line)?.translation == "新文档")
        } finally {
            resume.countDown()
            worker.shutdownNow()
        }
    }

    @Test fun stopAndSameTrackReloadInvalidateInFlightHints() {
        val bridge = PlaybackCallbackBridge()
        for (status in listOf(PlaybackStatus.IDLE, PlaybackStatus.ENDED)) {
            bridge.trackChanged(first)
            check(bridge.loadWithTimingHints(first) { bridge.stateChanged(status); xml } == null)
            check(bridge.lyricSource.hints == null)
        }
        bridge.trackChanged(first)
        check(bridge.loadWithTimingHints(first) {
            bridge.loadWithTimingHints(first) { "plain" }
            xml
        } == null)
        check(bridge.lyricSource.hints == null)
    }
}
