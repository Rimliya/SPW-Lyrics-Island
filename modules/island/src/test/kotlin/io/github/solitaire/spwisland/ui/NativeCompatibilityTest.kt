// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui

import io.github.solitaire.spwisland.core.Word
import org.junit.jupiter.api.Test
import java.awt.Font
import java.awt.font.TextHitInfo
import kotlin.math.abs

/** Compare the native geometry and lightweight lyric cursor with the previous Kotlin implementations. */
class NativeCompatibilityTest {
    @Test fun notchSilhouette() {
        for ((w, h) in listOf(248.0 to 60.0, 620.0 to 105.0, 1060.0 to 121.0)) {
            for (roundness in listOf(0, 60, 100)) for (reveal in listOf(.32, .83, 1.0, 1.02)) {
                val legacy = IslandNotchGeometry.silhouette(w, h, roundness, reveal)
                val native = IslandOutline.body(w, h, true, roundness, reveal)
                val area = legacy.bounds2D
                val step = maxOf(1, (w / 150).toInt())
                for (x in area.minX.toInt()..area.maxX.toInt() step step) for (y in 0..area.maxY.toInt() step 2) {
                    check(legacy.contains(x + .5, y + .5) == native.contains(x + .5, y + .5)) {
                        "Notch mismatch at ($x,$y) in $w x $h, radius $roundness, reveal $reveal"
                    }
                }
            }
        }
    }

    @Test fun lightweightKaraokeAfterForwardAndBackwardSeeks() {
        val words = listOf(Word(100, 260, "天"), Word(260, 260, " "), Word(390, 1020, "空"),
            Word(950, 1500, "blue"), Word(1500, 1501, "!"))
        val text = words.joinToString("") { it.text }
        val shaped = LyricTypography.shape(text, Font("Dialog", Font.PLAIN, 30))
        val cursor = LyricTextPlacement()
        fun caret(at: Int) = shaped.layout.getCaretInfo(if (at == text.length)
            TextHitInfo.trailing(at - 1) else TextHitInfo.leading(at))[0]
        val samples = listOf(-1L, 100L, 158L, 259L, 260L, 325L, 390L, 950L, 1018L, 1020L, 1500L, 1501L, 9000L)
        for (time in samples + samples.reversed()) {
            val cell = TimedKaraokeBoundary.at(text.length, words, time)
            val expected = if (cell.start >= text.length) shaped.right else
                caret(cell.start) + (caret(cell.end) - caret(cell.start)) * cell.progress.toFloat()
            val actual = cursor.calculate(shaped, text, words, time, 0f, 32f, true, false)
            check(actual.lightweight && abs(expected - actual.boundary) < .001f) { "Timing mismatch at $time" }
        }
    }
}
