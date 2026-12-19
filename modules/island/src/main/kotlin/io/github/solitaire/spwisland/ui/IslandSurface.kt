// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui

import io.github.solitaire.spwisland.ui.gpu.IslandGpuFrame
import java.awt.*
import java.awt.geom.AffineTransform
import java.awt.geom.Path2D
import io.github.solitaire.spwisland.core.performance
import io.github.solitaire.spwisland.platform.WindowsFramePower
import java.util.concurrent.atomic.AtomicReference
import javax.swing.JPanel

/** Stable translucent backing surface; animation changes the child silhouette, not the native bitmap. */
class IslandSurface(val island: IslandPanel) : JPanel(null) {
    internal var hoverPose = IslandHoverMotion.Pose.SHOWN
    @Volatile internal var presentedFrames = 0L
    internal val renderCapacity = Dimension()
    internal var gpuRedraw: (() -> Unit)? = null
    private val latestGpuFrame = AtomicReference<IslandGpuFrame?>()

    private val framePower = WindowsFramePower()
    internal var frameBudgetNs = 16_666_666L
    internal val preciseFrameTiming: Boolean
        get() = island.settings.performance.preciseFrameTiming && !hoverPose.fullyHidden &&
            frameBudgetNs < IslandFrameScheduler.PAUSED_INTERVAL_NS

    internal fun <T> duringFrame(work: () -> T): T =
        if (preciseFrameTiming && com.sun.jna.Platform.isWindows()) framePower.duringFrame(island.settings.performance, work) else work()

    init { isOpaque = false; isDoubleBuffered = false; island.isDoubleBuffered = false; add(island) }

    internal fun publishGpuFrame(frame: IslandGpuFrame) {
        latestGpuFrame.set(frame)
    }

    internal fun currentGpuFrame(): IslandGpuFrame? = latestGpuFrame.get()

    internal fun clearGpuFrame() {
        latestGpuFrame.set(null)
    }

    override fun paintChildren(graphics: Graphics) {
        // paintComponent clears Java2D. The GPU gets its final clear directly from the window tick.
        if (hoverPose.fullyHidden) return
        gpuRedraw?.let { it(); return }
        val g = graphics.create() as Graphics2D
        try {
            g.translate(island.x.toDouble(), island.y.toDouble())
            duringFrame { island.paintPresentation(g, island.frame(hoverPose)) }
            presentedFrames++
        } finally { g.dispose() }
    }

    override fun paintComponent(graphics: Graphics) {
        if (gpuRedraw != null) return
        val g = graphics.create() as Graphics2D
        try {
            g.composite = AlphaComposite.Clear
            g.fillRect(0, 0, width, height)
        } finally { g.dispose() }
    }

    fun inputRegion(): Shape {
        val shape = island.frame(hoverPose).shape
        val edge = BasicStroke(2f).createStrokedShape(shape)
        val offset = AffineTransform.getTranslateInstance(island.x.toDouble(), island.y.toDouble())
        // Each disjoint island winds once, in either direction. An even edge winding cannot
        // cancel its interior. Let the native hit mask rasterize the union in one pass,
        // avoiding an Area intersection of hundreds of almost coincident curves per frame.
        return Path2D.Double(Path2D.WIND_NON_ZERO).apply {
            append(shape.getPathIterator(offset), false)
            repeat(2) { append(edge.getPathIterator(offset), false) }
        }
    }
}
