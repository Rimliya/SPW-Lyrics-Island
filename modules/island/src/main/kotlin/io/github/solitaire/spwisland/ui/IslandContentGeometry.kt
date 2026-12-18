// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui

import io.github.solitaire.spwisland.core.HorizontalAnchor
import io.github.solitaire.spwisland.core.IslandAnchor
import io.github.solitaire.spwisland.core.IslandShape
import io.github.solitaire.spwisland.core.VerticalAnchor
import java.awt.Rectangle

/** Shares continuous content coordinates while matching the native window's integer anchors. */
internal data class IslandContentGeometry(val x: Float, val y: Float, val width: Float, val lyricHeight: Float) {
    companion object {
        fun from(main: Rectangle, animatedWidth: Double, animatedHeight: Double,
                 anchor: IslandAnchor, shape: IslandShape, cornerRoundness: Int): IslandContentGeometry {
            // IslandPlacement.bounds uses integer half sizes. A floating half here would move
            // centered text by half a pixel whenever the rounded window size changes parity.
            val outerX = when (anchor.horizontal) {
                HorizontalAnchor.LEFT -> 0.0
                HorizontalAnchor.CENTER -> main.width / 2 - animatedWidth / 2
                HorizontalAnchor.RIGHT -> main.width - animatedWidth
            }
            val outerY = when (anchor.vertical) {
                VerticalAnchor.TOP -> 0.0
                VerticalAnchor.CENTER -> main.height / 2 - animatedHeight / 2
                VerticalAnchor.BOTTOM -> main.height - animatedHeight
            }
            val inset = IslandGeometry.frameInset(animatedHeight, shape, cornerRoundness)
            return IslandContentGeometry((main.x + outerX + inset).toFloat(), (main.y + outerY).toFloat(),
                (animatedWidth - inset * 2).coerceAtLeast(1.0).toFloat(),
                animatedHeight.coerceAtLeast(1.0).toFloat())
        }
    }
}
