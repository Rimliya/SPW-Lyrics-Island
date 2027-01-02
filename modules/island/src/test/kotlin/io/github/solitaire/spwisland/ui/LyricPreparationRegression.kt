// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui

import io.github.solitaire.spwisland.core.*
import io.github.solitaire.spwisland.longtone.LongToneRule
import io.github.solitaire.spwisland.longtone.LongToneRuleContext
import io.github.solitaire.spwisland.longtone.LongToneRuleRegistry

private fun checkLayoutReuse() {
    var reads = 0
    val words = object : AbstractList<Word>() {
        override val size = 128
        override fun get(index: Int): Word {
            reads++
            return Word(index * 100L, index * 100L + 100L, "a")
        }
    }
    val line = LyricLine(0, 12800, "a".repeat(words.size), "Secondary", words)
    val snapshot = PlaybackSnapshot(null, line, 0, true, PlaybackStatus.READY, usesWordTiming = true)
    val settings = IslandSettings(translation = true)
    val cache = IslandLyricsLayout.Cache()
    val layout = cache.forSnapshot(snapshot, settings)
    val wide = layout.size(600)
    reads = 0
    repeat(60) {
        val current = cache.forSnapshot(snapshot.copy(positionMs = it * 16L), settings)
        check(current === layout && current.size(300).width <= 300 && current.size(600) == wide)
    }
    check(reads == 0) { "Cached layout scanned $reads words" }

    // Same start and text, but different timing or authoritative secondary text.
    val retimed = line.copy(words = listOf(Word(0, 12800, line.text)))
    check(cache.forSnapshot(snapshot.copy(line = retimed), settings).blocks.single().timedWords == retimed.words)
}

internal fun checkLyricPreparation() {
    checkLayoutReuse()
    fun row(start: Long, end: Long, text: String) = LyricLine(start, end, text, null, emptyList())
    val first = row(100, 500, "first")
    val callback = row(200, 700, "lead")
    val duet = row(200, 800, "duet")
    val short = row(300, 400, "short")
    val long = row(300, 900, "long")
    val last = row(600, 1000, "last")
    val timeline = PlaybackTimeline { 0L }
    timeline.lyricsChanged(listOf(last, long, duet, callback, short, first))
    timeline.playingChanged(true)
    timeline.positionChanged(120)
    timeline.lineChanged(callback)

    fun samples(profile: PerformanceProfile = PerformanceProfile.STANDARD): List<LyricLine?> {
        val current = timeline.snapshot()
        val result = mutableListOf<LyricLine?>()
        current.forEachPreparationSample(profile, { true }) { sample ->
            if (result.isEmpty()) check(sample === current)
            else check(sample.positionMs == sample.line?.startMs)
            result.add(sample.line)
        }
        return result
    }
    // Skip all simultaneous starts already reached by the callback, even ahead of the clock.
    check(samples() == listOf(callback, short, long, last))
    check(samples(PerformanceProfile.LOW) == listOf(callback, short))
    timeline.seek(900)
    check(samples() == listOf(last))
    timeline.seek(0)
    check(samples() == listOf(null, first, callback, duet))
    timeline.seek(300)
    check(samples() == listOf(long, last))

    // A large virtual document exposes both linear scans and lookups after cancellation.
    var reads = 0
    val dense = object : AbstractList<LyricLine>() {
        override val size = 65_536
        override fun get(index: Int): LyricLine {
            reads++
            return row(index.toLong(), index + 5L, "line $index")
        }
    }
    val seek = timeline.snapshot().copy(positionMs = 60_000, line = null, lyrics = dense)
    val prepared = mutableListOf<Long>()
    seek.forEachPreparationSample(PerformanceProfile.STANDARD, { prepared.isEmpty() }) {
        prepared.add(it.positionMs)
    }
    check(prepared == listOf(60_000L) && reads == 0)
    prepared.clear()
    seek.forEachPreparationSample(PerformanceProfile.STANDARD, { prepared.size < 2 }) {
        prepared.add(it.positionMs)
    }
    check(prepared == listOf(60_000L, 60_001L) && reads < 32)
    checkLongToneDurations()
    println("Lyric look-ahead, profile limits, seek, cancellation and long-tone checks passed")
}

private fun checkLongToneDurations() {
    val rules = LongToneRuleRegistry()
    for (text in listOf("歌", "あ", "나", "rain")) {
        check(!rules.isLongTone(Word(500, 1499, text)))
        check(rules.isLongTone(Word(500, 1500, text)))
    }
    check(!rules.isLongTone(Word(0, 1100, "can't")))
    val shortRule = object : LongToneRule {
        override val id = "short"
        override val priority = 300
        override fun matches(context: LongToneRuleContext) = context.normalizedText == "歌"
        override fun isLongTone(context: LongToneRuleContext) = context.durationMs >= 300
    }
    check(rules.withRule(shortRule).isLongTone(Word(0, 300, "歌")))
}

class LyricPreparationRegressionTest {
    @org.junit.jupiter.api.Test fun regression() = checkLyricPreparation()
}
