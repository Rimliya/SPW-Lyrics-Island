// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui

import com.sun.jna.Pointer
import io.github.solitaire.spwisland.core.*
import io.github.solitaire.spwisland.platform.SkikoRuntime
import io.github.solitaire.spwisland.platform.SpoutSender
import io.github.solitaire.spwisland.platform.SpoutMetrics
import io.github.solitaire.spwisland.platform.SpoutSceneDemand
import io.github.solitaire.spwisland.ui.gpu.IslandGpuFrame
import io.github.solitaire.spwisland.ui.gpu.IslandGpuScene
import io.github.solitaire.spwisland.ui.gpu.scoped
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.awt.AlphaComposite
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import javax.swing.SwingUtilities
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

/** One presentation step: the native frame plus the portability raster when the fallback asked for it. */
internal class SpoutAdvance(val scene: IslandGpuFrame, val scale: Double, val pixels: IntArray?)

/** Event-thread presentation state: offscreen panel, animation and the Java2D compatibility raster. */
internal class SpoutPresentation(report: (Throwable) -> Unit = {}) : AutoCloseable {
    private val activeLyrics = ActiveLyrics()
    private val panel = IslandPanel(object : PlaybackActions {
        override fun previous() {}; override fun toggle() {}; override fun next() {}
    }, report).apply {
        isDoubleBuffered = false; expanded = false; controlIsland = null; anchor = IslandAnchor.TOP_CENTER
        controlsAnimating = false; hoverSettled = true
    }
    private var frame: BufferedImage? = null
    private var lastSnapshot: PlaybackSnapshot? = null
    private var lastLines = emptyList<LyricLine>()
    private var width = 280.0
    private var height = 58.0

    /** Advances one presentation step. Only the Swing event thread may touch the panel. */
    fun advance(settings: IslandSettings, snapshot: PlaybackSnapshot, levels: FloatArray, dt: Double,
                compatibility: Boolean): SpoutAdvance {
        check(SwingUtilities.isEventDispatchThread())
        val output = settings.spout
        panel.settings = settings; panel.snapshot = snapshot
        val lines = activeLyrics.select(snapshot, settings.experimentalMultiLine)
        if (lines != lastLines || snapshot.track != lastSnapshot?.track) {
            panel.outgoing = lastSnapshot?.takeIf { it.track == snapshot.track }
            panel.transition = 0.0; lastLines = lines
        }
        lastSnapshot = snapshot
        panel.transition = if (settings.performance.animateLayout) (panel.transition + dt / .65).coerceAtMost(1.0) else 1.0
        panel.updateSpectrum(levels, dt)
        // 0.11+: lyric layouts are measured for the visible lines and upcoming lines are warmed off the EDT.
        panel.prepareLyrics(lines)
        val desired = panel.desiredSize(settings.maxWidth)
        val factor = if (settings.performance.animateLayout) 1 - exp(-dt * 15) else 1.0
        width += (desired.width - width) * factor; height += (desired.height - height) * factor
        if (abs(width - desired.width) < .01) width = desired.width.toDouble()
        if (abs(height - desired.height) < .01) height = desired.height.toDouble()
        panel.animatedWidth = width; panel.animatedHeight = height
        panel.setSize(width.roundToInt().coerceAtLeast(1), height.roundToInt().coerceAtLeast(1))
        // Background progress (fill / edge line) fades in only in the settled collapsed state, as on the desktop.
        panel.updateProgressTransition(dt)
        panel.doLayout()
        // Stable scale for normal lyrics; exceptionally tall multiline content must still fit.
        val scale = minOf(2.0, (output.width - 32.0) / settings.maxWidth,
            (output.height - 32.0) / maxOf(height, desired.height.toDouble()))
        val scene = panel.gpuFrame(IslandHoverMotion.Pose.SHOWN)
        return SpoutAdvance(scene, scale, if (compatibility) raster(settings, scale) else null)
    }

    /** Compatibility raster: the 0.12.1 Java2D painter, used only when the native painter is unavailable. */
    private fun raster(settings: IslandSettings, scale: Double): IntArray {
        val output = settings.spout
        if (frame?.width != output.width || frame?.height != output.height) {
            frame?.flush()
            frame = BufferedImage(output.width, output.height, BufferedImage.TYPE_INT_ARGB_PRE)
        }
        val image = frame!!
        val g = image.createGraphics()
        try {
            g.composite = AlphaComposite.Clear; g.fillRect(0, 0, image.width, image.height)
            g.composite = AlphaComposite.SrcOver
            g.translate((image.width - panel.width * scale) / 2, (image.height - panel.height * scale) / 2)
            g.scale(scale, scale); panel.paint(g)
        } finally { g.dispose() }
        return (image.raster.dataBuffer as DataBufferInt).data
    }

    internal fun awaitLyricsPreparation(timeoutMs: Long = 5_000) = panel.awaitLyricsPreparation(timeoutMs)

    override fun close() { panel.close(); frame?.flush(); frame = null }
}

/**
 * Native painter: draws the Spout presentation straight into the sender's frame buffer, so a frame is
 * rasterized once and uploaded without a second CPU copy. Owned by the sender thread, closed by its caller.
 */
internal class SkiaSpoutPainter : AutoCloseable {
    private val lock = Object()
    private var scene: IslandGpuScene? = null
    private var surface: Surface? = null
    private var buffer: Pointer? = null
    private var previousHover: IslandHoverGeometry.Frame? = null
    private var padding = 0
    private var width = 0
    private var height = 0
    private var closed = false

    /** Returns the transparent rows at each edge. A closed painter must never submit a stale buffer. */
    fun paint(target: Pointer, outputWidth: Int, outputHeight: Int, advance: SpoutAdvance): Int? {
        synchronized(lock) {
            if (closed) return null
            // Skiko must be loaded before the first Skia object exists; the desktop renderer may have done it already.
            val painter = scene ?: newScene()
            val destination = surfaceFor(target, outputWidth, outputHeight)
            val frame = advance.scene
            val canvas = destination.canvas
            val oldPadding = padding
            padding = 0 // A failed paint must force a full clear on retry.
            if (oldPadding == 0) canvas.clear(0) else canvas.scoped {
                canvas.clipRect(Rect.makeLTRB(0f, oldPadding.toFloat(), outputWidth.toFloat(),
                    (outputHeight - oldPadding).toFloat()))
                canvas.clear(0)
            }
            val hover = frame.hoverGeometry(previousHover)
            previousHover = hover
            val top = ((outputHeight - frame.height * advance.scale) / 2).toFloat()
            val scale = advance.scale.toFloat()
            canvas.scoped {
                canvas.translate(((outputWidth - frame.width * advance.scale) / 2).toFloat(), top)
                canvas.scale(scale, scale)
                painter.paint(canvas, frame, hover)
            }
            destination.flush()
            // The entire scene is clipped to hover.shape. Round outwards and keep two
            // guard rows for antialiasing. The next clear must erase this frame's extent.
            val bounds = hover.shape.bounds2D
            padding = (minOf(top + bounds.minY * scale, outputHeight - top - bounds.maxY * scale)
                .toInt() - 2).coerceIn(0, (outputHeight - 1) / 2)
            return padding
        }
    }

    private fun newScene(): IslandGpuScene {
        SkikoRuntime.load()
        return IslandGpuScene(spout = true).also { scene = it }
    }

    private fun surfaceFor(target: Pointer, outputWidth: Int, outputHeight: Int): Surface {
        val existing = surface
        // A replacement Memory allocation can reuse the same native address.
        if (existing != null && buffer === target && width == outputWidth && height == outputHeight) return existing
        existing?.close()
        surface = null
        padding = 0
        val created = Surface.makeRasterDirect(ImageInfo(outputWidth, outputHeight, ColorType.BGRA_8888,
            ColorAlphaType.PREMUL), Pointer.nativeValue(target), outputWidth * 4)
        surface = created; buffer = target; width = outputWidth; height = outputHeight
        return created
    }

    /** Drops Skia state for a reconfiguration; unlike close(), the painter stays usable afterwards. */
    fun reset() = synchronized(lock) { release() }

    private fun release() {
        surface?.close(); surface = null
        scene?.close(); scene = null
        buffer = null; previousHover = null; padding = 0; width = 0; height = 0
    }

    override fun close() = synchronized(lock) { closed = true; release() }
}

internal class SpoutOutput(private val report: (Throwable) -> Unit) : AutoCloseable {
    private val sender = SpoutSender(report)
    private val painter = SkiaSpoutPainter()
    private var presentation: SpoutPresentation? = null
    private var configuration: SpoutSettings? = null
    private var compatibility = false
    private var nextFrame = 0L
    private var lastFrame = 0L
    private var failed = false
    private var session = 0L
    private var metrics: SpoutMetrics? = null
    private var lowPerformance = false
    private val demand = SpoutSceneDemand(report)
    private val cadence = SpoutIdleCadence()
    private var quiet = false

    fun wantsFrames(output: SpoutSettings, now: Long): Boolean = demand.active(output, now)

    fun tick(settings: IslandSettings, snapshot: PlaybackSnapshot, levels: FloatArray, now: Long) {
        val wanted = settings.spout.takeIf { wantsFrames(it, now) }
        if (wanted != configuration || lowPerformance != settings.lowPerformance) {
            lowPerformance = settings.lowPerformance
            metrics = null
            nextFrame = 0
            lastFrame = 0
        }
        if (wanted != configuration) {
            cadence.reset()
            quiet = false
            configuration = wanted; failed = false; nextFrame = 0; lastFrame = 0
            sender.configure(wanted)
            if (wanted == null) {
                presentation?.close()
                presentation = null
            }
            // The native painter is retried for every configuration; a failure falls back to the raster path.
            compatibility = System.getProperty("spw.spout.renderer") == "software"
            painter.reset()
        }
        if (wanted == null || failed || !sender.ready) return
        val settled = cadence.settled(settings, snapshot, now)
        if (settled != quiet) {
            quiet = settled
            metrics = null
            nextFrame = 0
        }
        if (now < nextFrame) return
        if (!compatibility && sender.nativeFramesFailed) {
            compatibility = true
            metrics = null
        }
        val period = when {
            quiet -> 1_000_000_000L
            settings.lowPerformance -> 67_000_000L
            else -> 1_000_000_000L / wanted.fps
        }
        nextFrame = if (nextFrame == 0L || now - nextFrame >= period) now + period else nextFrame + period
        val dt = if (lastFrame == 0L) period / 1e9 else ((now - lastFrame) / 1e9).coerceIn(0.0, .1)
        lastFrame = now
        val start = System.nanoTime()
        val window = metrics ?: SpoutMetrics(++session, start).also { metrics = it }
        window.poll(start)?.let { stats ->
            val target = if (quiet) 1 else if (lowPerformance) 15 else wanted.fps
            println(stats.format(if (compatibility) "java2d" else "skia", target))
        }
        window.attempt()
        try {
            val advance = (presentation ?: SpoutPresentation(report).also { presentation = it })
                .advance(settings, snapshot, levels, dt, compatibility)
            if (compatibility) sender.offer(advance.pixels!!, window, start)
            else sender.offerNative(window, start) { target, width, height -> painter.paint(target, width, height, advance) }
        } catch (error: Throwable) {
            window.error()
            failed = true; sender.configure(null); painter.reset(); report(error)
        }
    }

    // The native scheduler already subtracts time spent preparing the frame. Use the same
    // starting point, otherwise rounding and subtracting it twice can request an early tick.
    fun intervalFrom(started: Long): Long? = if (configuration == null || failed || !sender.ready) null else
        nextSpoutInterval(started, nextFrame, quiet)

    val needsPreciseTiming: Boolean
        get() = !lowPerformance && !quiet && !failed && configuration != null && sender.ready

    fun nextDelayMs(): Int? {
        if (configuration == null || failed || !sender.ready) return null
        return (((intervalFrom(System.nanoTime()) ?: 1L) + 999_999L) / 1_000_000L).toInt()
    }

    override fun close() {
        demand.close(); sender.close(); painter.close(); presentation?.close(); presentation = null
    }
}
