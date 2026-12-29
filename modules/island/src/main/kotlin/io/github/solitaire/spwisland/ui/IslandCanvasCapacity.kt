// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui

import io.github.solitaire.spwisland.core.IslandAnchor
import io.github.solitaire.spwisland.core.IslandSettings
import io.github.solitaire.spwisland.core.VerticalAnchor
import io.github.solitaire.spwisland.core.vibrateOnBass
import java.awt.Rectangle

/** Grow immediately; reclaim a materially oversized backing canvas only after a settled interval. */
internal class IslandCanvasCapacity(private val shrinkDelayNs: Long = 2_000_000_000L) {
    var width = 0
        private set
    var height = 0
        private set
    private var candidateWidth = 0
    private var candidateHeight = 0
    private var candidateSince: Long? = null
    private var reservation: QueueReservation? = null

    // The queue's landing area depends on the work area and lyric pivot, not the animation phase.
    // Keep one geometry snapshot so idle frames need no synthetic control or queue objects.
    private class QueueReservation(screen: Rectangle, main: Rectangle, val anchor: VerticalAnchor, val maxWidth: Int) {
        val screen = Rectangle(screen)
        val main = Rectangle(main)
        val bounds = ControlIsland.place(screen, main, anchor, maxWidth, expansion = 1.0, queueReveal = 1.0)
            ?.panelBounds(main) ?: this.main
    }

    /** Reserve the fully open queue before hover. Only the backing window uses these bounds. */
    fun place(screen: Rectangle, main: Rectangle, island: Rectangle, anchor: IslandAnchor,
              settings: IslandSettings, desiredHeight: Int, reservedLyricsHeight: Int,
              current: Rectangle?, now: Long, settled: Boolean): Rectangle {
        val queue = settings.controlPlaybackQueue
        val padding = IslandHoverGeometry.padding(main.width, main.height, settings.notch)
        if (settings.vibrateOnBass) IslandBassMotion.reserve(padding, settings.notch)
        fun padded(rect: Rectangle) = Rectangle(rect.x - padding.left, rect.y - padding.top,
            rect.width + padding.left + padding.right, rect.height + padding.top + padding.bottom).intersection(screen)
        val visible = padded(island)
        val placement = if (queue) {
            val full = reservation?.takeIf {
                it.screen == screen && it.main == main && it.anchor == anchor.vertical && it.maxWidth == settings.maxWidth
            } ?: QueueReservation(screen, main, anchor.vertical, settings.maxWidth).also { reservation = it }
            padded(full.bounds).apply { add(visible) }
        } else visible
        val minWidth = if (queue) maxOf(settings.maxWidth, ControlIsland.QUEUE_WIDTH) else settings.maxWidth
        val lyricHeight = maxOf(main.height, desiredHeight)
        val contentHeight = if (queue) maxOf(lyricHeight, reservedLyricsHeight) + ControlIsland.QUEUE_EXTENT
            else maxOf(lyricHeight, reservedLyricsHeight + ControlIsland.EXTENT)
        val minHeight = maxOf(contentHeight, settings.fontSize * 4 + ControlIsland.EXTENT + 60)
        val margins = IslandHoverGeometry.padding(maxOf(minWidth, main.width), minHeight, settings.notch)
        if (settings.vibrateOnBass) IslandBassMotion.reserve(margins, settings.notch)
        update(maxOf(minWidth + margins.left + margins.right, placement.width),
            maxOf(minHeight + margins.top + margins.bottom, placement.height), now, settled)

        // Opaque peers still need to fit only the currently visible island.
        if (current == null) return visible
        val preferred = IslandPlacement.bounds(screen, IslandPlacement.anchorPoint(placement, anchor),
            width, height, anchor)
        return IslandPlacement.stableCanvasBounds(screen, placement, preferred, current)
    }

    fun update(requiredWidth: Int, requiredHeight: Int, now: Long, settled: Boolean) {
        val wantedWidth = requiredWidth.coerceAtLeast(1)
        val wantedHeight = requiredHeight.coerceAtLeast(1)
        if (wantedWidth > width || wantedHeight > height) {
            width = maxOf(width, wantedWidth)
            height = maxOf(height, wantedHeight)
            candidateSince = null
            return
        }
        val oversized = width - wantedWidth >= 64 && wantedWidth * 4L <= width * 3L ||
            height - wantedHeight >= 64 && wantedHeight * 4L <= height * 3L
        if (!settled || !oversized) {
            candidateSince = null
            return
        }
        if (candidateSince == null || candidateWidth != wantedWidth || candidateHeight != wantedHeight) {
            candidateWidth = wantedWidth
            candidateHeight = wantedHeight
            candidateSince = now
        } else if (now - candidateSince!! >= shrinkDelayNs) {
            width = wantedWidth
            height = wantedHeight
            candidateSince = null
        }
    }

    fun reset() {
        width = 0
        height = 0
        candidateSince = null
        reservation = null
    }
}
