// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui

import io.github.solitaire.spwisland.ui.gpu.IslandGpuFrame
import java.awt.*
import java.awt.geom.AffineTransform
import java.awt.geom.Area
import java.util.concurrent.atomic.AtomicReference
import javax.swing.JPanel

/** Stable translucent backing surface; animation changes the child silhouette, not the native bitmap. */
class IslandSurface(val island: IslandPanel) : JPanel(null) {
    internal var hoverPose = IslandHoverMotion.Pose.SHOWN
    @Volatile internal var presentedFrames = 0L
    internal val renderCapacity = Dimension()
    internal var gpuRedraw: (() -> Unit)? = null
    private val latestGpuFrame = AtomicReference<IslandGpuFrame?>()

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
            island.paintPresentation(g, IslandHoverGeometry.frame(island.width, island.height,
                island.settings.shape, island.settings.cornerRoundness, island.settings.squircle, hoverPose))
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
        val shape = IslandGeometry.silhouette(island.width, island.height, island.settings.shape,
            island.settings.cornerRoundness, island.settings.squircle)
        // The region includes the antialiased outer edge instead of clipping it to a hard pixel boundary.
        val padded = Area(shape).apply { add(Area(BasicStroke(2f).createStrokedShape(shape))) }
        return AffineTransform.getTranslateInstance(island.x.toDouble(), island.y.toDouble()).createTransformedShape(padded)
    }
}