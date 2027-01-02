// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui

import io.github.solitaire.spwisland.core.*
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*

class IslandLayoutReuseTest {
    private val line = LyricLine(0, 2000, "One", null, listOf(Word(0, 2000, "One")))
    private val snap = PlaybackSnapshot(Track("A", "", ""), line, 0, true, PlaybackStatus.READY)
    private val options = IslandSettings()

    @Test fun hoverMaskReusesTheContourOnlyWithTheSameBassInset() {
        fun frame(previous: IslandHoverGeometry.Frame?, inset: Double) =
            IslandHoverGeometry.frame(360, 80, options.shape, options.cornerRoundness, options.squircle,
                IslandHoverMotion.Pose.SHOWN, previous, inset = inset)
        val first = frame(null, 0.0)
        assertSame(first, frame(first, 0.0))
        val pulse = frame(first, 2.0)
        assertNotSame(first, pulse)
        assertSame(pulse, frame(pulse, 2.0))
        assertNotSame(pulse, frame(pulse, 0.0))
    }

    @Test fun selectionReusesOnlyTheSameSourceLineAndHandlesGaps() {
        val selector = ActiveLyrics()
        val one = selector.select(snap, false)
        assertSame(one, selector.select(snap.copy(positionMs = 30), false))
        val replacement = line.copy()
        assertSame(replacement, selector.select(snap.copy(line = replacement), false).single())
        assertTrue(selector.select(snap.copy(line = null), false).isEmpty())
        assertSame(line, selector.select(snap, true).single())
    }

    @Test fun steadyFramesReuseLayoutButAllPresentationInputsCanInvalidateIt() {
        val cache = IslandLyricsLayout.Cache()
        val first = cache.forSnapshot(snap, options)
        assertSame(first, cache.forSnapshot(snap.copy(positionMs = 80), options.copy()))
        assertNotSame(first, cache.forSnapshot(snap.copy(usesWordTiming = !snap.usesWordTiming), options))
        assertNotSame(first, cache.forSnapshot(snap, options.copy(fontSize = 35)))
        assertSame(first, cache.forSnapshot(snap, options))
        val second = line.copy(text = "Two")
        assertEquals("Two", cache.forSnapshot(snap.copy(line = second), options, emptyList()).blocks.single().main)
        assertEquals("One", cache.forSnapshot(snap, options, emptyList()).blocks.single().main)
        assertEquals(2, cache.forSnapshot(snap, options, listOf(line, second)).blocks.size)
        val noLine = snap.copy(line = null)
        assertEquals("A", cache.forSnapshot(noLine, options).blocks.single().main)
        val changed = noLine.copy(track = Track("B", "", ""))
        assertEquals("B", cache.forSnapshot(changed, options).blocks.single().main)
    }

    @Test fun backgroundPreparationAndDrawingCannotMixKeysAndLayouts() {
        val cache = IslandLyricsLayout.Cache()
        val pool = Executors.newFixedThreadPool(2)
        try {
            val tasks = (0..1).map { id ->
                pool.submit {
                    val rows = List(14) { index -> snap.copy(line = line.copy(text = "row $id $index")) }
                    repeat(2_000) { index ->
                        val next = rows[(index / 7) % rows.size]
                        val layout = cache.forSnapshot(next, options)
                        assertEquals(next.line?.text, layout.blocks.single().main)
                    }
                }
            }
            tasks.forEach { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }
}
