// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui

import io.github.solitaire.spwisland.core.*
import java.awt.Font
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import io.github.solitaire.spwisland.longtone.LongToneAnalysis

/** Prepares a few imminent lines without waiting on the presentation thread or warming an entire song. */
internal class IslandLyricsPreparation(private val layouts: IslandLyricsLayout.Cache,
                                      private val longTones: LongToneAnalysis,
                                      private val report: (Throwable) -> Unit) : AutoCloseable {
    private val worker = ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, ArrayBlockingQueue(1),
        { task -> Thread(task, "island-lyrics-preparation").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardOldestPolicy()).apply { allowCoreThreadTimeOut(true) }
    private var track: Track? = null
    private var line: LyricLine? = null
    private var lyrics: List<LyricLine>? = null
    private var settings: IslandSettings? = null
    private var coverRgb: Int? = null
    private var position = 0L
    @Volatile private var generation = 0L
    @Volatile private var closed = false
    private val heightLock = Any()
    private var heightSettings: HeightSettings? = null
    @Volatile var preparedHeight = 0
        private set
    private var analyzedTrack: Track? = null

    fun update(snapshot: PlaybackSnapshot, nextSettings: IslandSettings) {
        if (closed) return
        val jumped = abs(snapshot.positionMs - position) > 3_000
        position = snapshot.positionMs
        if (!jumped && track == snapshot.track && line == snapshot.line && lyrics === snapshot.lyrics &&
            settings == nextSettings && coverRgb == snapshot.metadata.coverRgb) return
        val nextHeightSettings = HeightSettings(nextSettings.fontFamily, nextSettings.fontWeight,
            nextSettings.fontSize, nextSettings.translation, nextSettings.experimentalMultiLine,
            nextSettings.karaoke, nextSettings.forceKaraoke)
        val resetHeight = track != snapshot.track || lyrics !== snapshot.lyrics || heightSettings != nextHeightSettings
        track = snapshot.track; line = snapshot.line; lyrics = snapshot.lyrics
        settings = nextSettings; coverRgb = snapshot.metadata.coverRgb
        heightSettings = nextHeightSettings
        val request = synchronized(heightLock) {
            if (resetHeight) preparedHeight = 0
            ++generation
        }
        try {
            worker.execute {
                if (!isCurrent(request)) return@execute
                runCatching { prepare(snapshot, nextSettings, request) }.onFailure(report)
            }
        } catch (_: RejectedExecutionException) { /* Closing the panel cancels optional preparation. */ }
    }

    private fun isCurrent(request: Long) = !closed && request == generation

    private fun prepare(snapshot: PlaybackSnapshot, settings: IslandSettings, request: Long) {
        if (analyzedTrack != snapshot.track) {
            longTones.clear()
            analyzedTrack = snapshot.track
        }
        val profile = settings.performance
        snapshot.forEachPreparationSample(profile, { isCurrent(request) }) { sample ->
            val layout = layouts.forSnapshot(sample, settings)
            synchronized(heightLock) {
                if (closed || request != generation) return
                preparedHeight = maxOf(preparedHeight, layout.preferredHeight)
            }
            for (block in layout.blocks) {
                if (!isCurrent(request)) return
                // The native GPU painter uses outlines for every line, including low-performance text.
                block.shapedMain.outline
                block.shapedSub?.outline
                if (settings.karaoke && profile.detailedKaraoke && block.timedWords.isNotEmpty()) {
                    if (!isCurrent(request)) return
                    if (block.allowLongTone) longTones.forWords(block.timedWords)
                    if (!isCurrent(request)) return
                    WordGeometry.ready(block.shapedMain, block.main, block.timedWords)
                }
            }
        }
        if (!isCurrent(request)) return
        LyricTypography.shape(trackLabel(snapshot.track), SystemUiFont.derive(Font.PLAIN, 12f))
    }

    /** Test hook: waits until already queued line preparation has run. */
    internal fun awaitIdle(timeoutMs: Long = 5_000) {
        if (closed) return
        val done = CountDownLatch(1)
        try {
            worker.execute { done.countDown() }
        } catch (_: RejectedExecutionException) {
            return
        }
        done.await(timeoutMs, TimeUnit.MILLISECONDS)
    }

    override fun close() {
        synchronized(heightLock) { closed = true; generation++; preparedHeight = 0 }
        worker.shutdownNow()
    }

    private data class HeightSettings(val family: String, val weight: LyricFontWeight, val size: Int,
        val translation: Boolean, val multiLine: Boolean, val karaoke: Boolean, val forceKaraoke: Boolean)

    companion object {
        fun trackLabel(track: Track?): String = listOfNotNull(track?.title, track?.artist)
            .filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "在 SPW 中播放音乐" }
    }
}

/** Prepare the current frame before searching ahead. A newer seek can supersede any sample. */
internal inline fun PlaybackSnapshot.forEachPreparationSample(
    profile: PerformanceProfile,
    isCurrent: () -> Boolean,
    prepare: (PlaybackSnapshot) -> Unit
) {
    if (!isCurrent()) return
    prepare(this)
    if (!isCurrent()) return
    var index = lyrics.firstStartingAfter(reachedLyricPositionMs)
    var remaining = profile.lyricLookAhead
    while (remaining > 0 && index < lyrics.size && isCurrent()) {
        val next = lyrics[index++]
        if (next.text.isBlank()) continue
        prepare(copy(line = next, positionMs = next.startMs))
        remaining--
    }
}
