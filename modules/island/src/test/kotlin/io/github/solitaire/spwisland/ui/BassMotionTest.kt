// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui

import io.github.solitaire.spwisland.core.*
import java.awt.Point
import java.awt.Rectangle
import javax.swing.SwingUtilities
import kotlin.math.abs
import org.junit.jupiter.api.Test

class BassMotionTest {
    @Test fun requestsProcessAudioOnlyWhenNeeded() {
        val changes = mutableListOf<Boolean>()
        val capture = WindowSpectrumCapture { changes += it }
        val off = IslandSettings(spectrumLayout = SpectrumLayout.NONE)
        val on = off.copy(bassVibration = true)
        val hidden = IslandHoverMotion.Pose.HIDDEN
        val shown = IslandHoverMotion.Pose.SHOWN
        capture.update(off, true, shown, 0)
        capture.update(on.copy(enabled = false), true, hidden, 1000)
        capture.update(on.copy(lowPerformance = true), true, shown, 2000)
        check(changes.isEmpty())
        capture.update(on, true, shown, 3000)
        capture.update(on, true, hidden, 4000)
        capture.update(on, true, hidden, 600_000_000)
        check(changes == listOf(true, false))
        capture.update(on, true, shown, 700_000_000)
        capture.update(off, true, shown, 700_000_001)
        check(changes == listOf(true, false, true, false))
    }

    @Test fun respondsToAdjacentHitsAndStopsAtSilence() {
        val motion = IslandBassMotion()
        val attack = motion.update(1f, .016)
        val tail = motion.update(0f, .016)
        check(attack in 4.0..6.0 && tail in 0.0..attack && motion.update(1f, .016) > tail)
        repeat(30) { motion.update(0f, .016) }
        check(motion.update(Float.NaN, .016) == 0.0)
        check(motion.update(4f, .050) <= IslandBassMotion.MARGIN)
        motion.reset()
        check(motion.update(0f, .016) == 0.0)
        check(IslandBassMotion.margin(Rectangle(0, 0, 500, 60), false, 500, 60) == 0)
    }

    @Test fun desktopRimLeavesTextStationaryAndUsesTheSameGpuAndInputContour() {
        SwingUtilities.invokeAndWait {
            val actions = object : PlaybackActions {
                override fun previous() {}
                override fun toggle() {}
                override fun next() {}
            }
            val screen = Rectangle(-1920, 0, 1920, 1040)
            IslandPanel(actions).use { panel ->
                for (shape in IslandShape.entries) for (smooth in listOf(false, true)) {
                    val settings = IslandSettings(shape = shape, squircle = smooth, bassVibration = true)
                    panel.settings = settings
                    val anchor = IslandAnchor.TOP_CENTER
                    val margin = IslandBassMotion.margin(screen, settings.notch, 481, 65)
                    val area = IslandBassMotion.workArea(screen, settings.notch, margin)
                    val main = IslandPlacement.bounds(area, Point(-960, 0), 481, 65, anchor)
                    val canvas = IslandCanvasCapacity().place(screen, main, main, anchor, settings, 65, 65,
                        null, 0L, settled = true)
                    panel.animatedWidth = 481.0
                    panel.animatedHeight = 65.0
                    var stable: Pair<Float, Float>? = null
                    for (pulse in listOf(0.0, .35, 1.5, 3.15, 6.0, 0.0)) {
                        panel.place(main, canvas, pulse)
                        val current = Rectangle(panel.mainBounds).apply { translate(panel.x + canvas.x, panel.y + canvas.y) }
                        check(current == main)
                        check(canvas.contains(Rectangle(panel.bounds).apply { translate(canvas.x, canvas.y) }))
                        val gpu = panel.gpuFrame(IslandHoverMotion.Pose.SHOWN, panel.x, panel.y)
                        val origin = (gpu.content.x + panel.x) to (gpu.content.y + panel.y)
                        check(stable == null || origin == stable)
                        stable = origin
                        val mask = panel.frame()
                        check(mask.maskKey == gpu.hoverGeometry().maskKey)
                        val box = mask.shape.bounds2D
                        check(abs(box.height - (64.0 + pulse * if (settings.notch) 1 else 2)) < .01)
                        if (settings.notch) check(panel.y + canvas.y == screen.y)
                    }
                }
            }
        }
    }
}
