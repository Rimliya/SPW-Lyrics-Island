// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.core

import io.github.solitaire.spwisland.host.ExternalSplReader
import io.github.solitaire.spwisland.ui.IslandLyricsLayout
import kotlin.random.Random

class LyricGapTest {
    @org.junit.jupiter.api.Test fun previewAndReturnToTitle() {
        val selector = ActiveLyrics()
        fun row(start: Long, end: Long, text: String, explicitEnd: Boolean = end > start) =
            LyricLine(start, end, text, null, emptyList(), explicitEnd)
        // Explicit end: hold for 1s after end, then advance early to next line (or song title on last line).
        val first = row(10_000, 13_000, "first")
        val nextA = row(20_000, 23_000, "nextA")
        val nextB = row(20_000, 24_000, "nextB")
        val last = row(24_500, 27_000, "last")
        val gapLines = listOf(first, nextA, nextB, last)
        val track = Track("Song Title", "Artist", "")
        val base = PlaybackSnapshot(track, null, 0, true, PlaybackStatus.READY)
        // Before first lyric: show title.
        check(selector.select(base.copy(positionMs = 5_000, lyrics = gapLines), true).isEmpty())
        check(selector.select(base.copy(positionMs = 5_000, lyrics = gapLines), false).isEmpty())
        // Within 1s after first ends: hold first.
        check(selector.select(base.copy(positionMs = 13_999, line = first, lyrics = gapLines), true) == listOf(first))
        check(selector.select(base.copy(positionMs = 13_999, line = first, lyrics = gapLines), false) == listOf(first))
        // At 1s after first ends with no new line: advance early to next line(s).
        check(selector.select(base.copy(positionMs = 14_000, line = first, lyrics = gapLines), true) == listOf(nextA, nextB))
        check(selector.select(base.copy(positionMs = 14_000, line = first, lyrics = gapLines), false) == listOf(nextA))
        // Gap shorter than 1s (24_000 -> 24_500): hold until next line starts naturally.
        check(selector.select(base.copy(positionMs = 24_499, line = nextB, lyrics = gapLines), true) == listOf(nextB))
        check(selector.select(base.copy(positionMs = 24_499, line = nextB, lyrics = gapLines), false) == listOf(nextB))
        // Last line: hold for 1s after end, then empty list -> IslandLyricsLayout falls back to track title.
        check(selector.select(base.copy(positionMs = 27_999, line = last, lyrics = gapLines), true) == listOf(last))
        check(selector.select(base.copy(positionMs = 27_999, line = last, lyrics = gapLines), false) == listOf(last))
        val afterLast = base.copy(positionMs = 28_000, line = last, lyrics = gapLines)
        check(selector.select(afterLast, true).isEmpty())
        check(selector.select(afterLast, false).isEmpty())
        val titleLayout = IslandLyricsLayout.Cache().forSnapshot(afterLast, IslandSettings(), emptyList())
        check(titleLayout.blocks.single().line == null && titleLayout.blocks.single().main == "Song Title")

        // No explicit end: advance at 4s after start (or next line if earlier), and show title 4s after last line.
        val lrc = ExternalSplReader.read(
            "[00:10.00]short\n[00:12.00]gap\n[00:25.00]ending",
            durationMs = 60_000
        ).map { row(it.startMs, it.endMs, it.text, it.hasExplicitEnd) }
        check(lrc.all { !it.hasExplicitEnd })
        check(selector.select(base.copy(positionMs = 11_999, line = lrc[0], lyrics = lrc), true) == listOf(lrc[0]))
        check(selector.select(base.copy(positionMs = 12_000, line = lrc[1], lyrics = lrc), true) == listOf(lrc[1]))
        check(selector.select(base.copy(positionMs = 15_999, line = lrc[1], lyrics = lrc), true) == listOf(lrc[1]))
        check(selector.select(base.copy(positionMs = 15_999, line = lrc[1], lyrics = lrc), false) == listOf(lrc[1]))
        check(selector.select(base.copy(positionMs = 16_000, line = lrc[1], lyrics = lrc), true) == listOf(lrc[2]))
        check(selector.select(base.copy(positionMs = 16_000, line = lrc[1], lyrics = lrc), false) == listOf(lrc[2]))
        check(selector.select(base.copy(positionMs = 28_999, line = lrc[2], lyrics = lrc), true) == listOf(lrc[2]))
        check(selector.select(base.copy(positionMs = 29_000, line = lrc[2], lyrics = lrc), true).isEmpty())
        check(selector.select(base.copy(positionMs = 29_000, line = lrc[2], lyrics = lrc), false).isEmpty())

        // Host LRC with synthesized end == nextStart is also detected as lacking explicit end times.
        val hostLrcTimeline = PlaybackTimeline { 0L }
        hostLrcTimeline.trackChanged(track)
        hostLrcTimeline.playingChanged(true)
        hostLrcTimeline.lyricsChanged(listOf(
            row(10_000, 12_000, "a"),
            row(12_000, 25_000, "b"),
            row(25_000, 60_000, "c"),
        ))
        check(hostLrcTimeline.snapshot().lyrics.all { !it.hasExplicitEnd })

        // Compare with a direct scan on shuffled rows, including tied ends, zero durations, gaps and blanks.
        val random = Random(65)
        val plainBase = PlaybackSnapshot(null, null, 0, true, PlaybackStatus.READY)
        repeat(12) {
            val lines = List(40) { i ->
                val start = random.nextLong(1, 20_000)
                val explicit = random.nextBoolean()
                val end = if (explicit) start + random.nextLong(1, 2_500) else start
                row(start, end, if (i % 11 == 0) " " else "row$i", explicitEnd = explicit)
            }
            val nonBlank = lines.filter { it.text.isNotBlank() }
            val nextDistinctStart = nonBlank.map { it.startMs }.distinct().sorted().zipWithNext().toMap()
            fun activeEnd(line: LyricLine) = if (line.hasExplicitEnd) line.endMs
                else minOf(line.startMs + ActiveLyrics.IMPLICIT_END_DURATION_MS, nextDistinctStart[line.startMs] ?: Long.MAX_VALUE)
            for (time in List(80) { random.nextLong(26_000) }) {
                val callback = if (random.nextBoolean()) null else lines.random(random)
                val snapshot = plainBase.copy(positionMs = time, line = callback, lyrics = lines)
                val reached = maxOf(time, callback?.startMs ?: 0L)
                val started = nonBlank.filter { it.startMs <= reached }
                val active = started.filter { activeEnd(it) > reached }
                val expected = if (active.isNotEmpty()) {
                    active.sortedWith(compareBy<LyricLine> { it.startMs }.thenBy { activeEnd(it) })
                } else {
                    val ended = started.withIndex().maxWithOrNull(
                        compareBy<IndexedValue<LyricLine>> { activeEnd(it.value) }.thenBy { -it.index }
                    )?.value
                    when {
                        ended == null -> emptyList()
                        reached < ActiveLyrics.advanceAtMs(ended) -> listOf(ended)
                        else -> {
                            val upcomingStart = nonBlank.filter { it.startMs > reached }.minOfOrNull { it.startMs }
                            if (upcomingStart == null) emptyList()
                            else nonBlank.filter { it.startMs == upcomingStart }
                                .sortedWith(compareBy<LyricLine> { it.startMs }.thenBy { activeEnd(it) })
                        }
                    }
                }
                check(selector.select(snapshot, true) == expected) { "Selection mismatch at $reached ms" }
            }
        }
        val simultaneous = List(900) { row(10, 30, "voice$it") }
        check(selector.select(plainBase.copy(lyrics = simultaneous, positionMs = 10), true) == simultaneous)
        check(selector.select(plainBase.copy(lyrics = simultaneous, positionMs = 30), true) == listOf(simultaneous.first()))
        check(selector.select(plainBase.copy(lyrics = simultaneous, positionMs = 1030), true).isEmpty())
        check(selector.select(plainBase.copy(lyrics = simultaneous, positionMs = 9), true).isEmpty())
        check(selector.select(base.copy(positionMs = 20_200, line = first, lyrics = gapLines), false) == listOf(nextB))
        check(ActiveLyrics.advanceAtMs(row(1, Long.MAX_VALUE, "edge")) == Long.MAX_VALUE)
    }
}
