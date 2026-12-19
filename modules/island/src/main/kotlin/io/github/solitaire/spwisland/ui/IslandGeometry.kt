// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui

import io.github.solitaire.spwisland.core.IslandShape
import java.awt.geom.AffineTransform
import java.awt.Shape

object IslandGeometry {
    private data class SilhouetteKey(val width: Int, val height: Int, val shape: IslandShape,
                                     val roundness: Int, val squircle: Boolean)
    private var cachedKey: SilhouetteKey? = null
    private var cachedShape: Shape? = null

    internal fun bodyStretch(width: Double, height: Double) = minOf(height * 1.25, width * .16)

    internal fun attachmentSpread(width: Double, height: Double) =
        bodyStretch(width, height) + minOf(height * .85, width * .14)

    internal fun notchRadius(width: Double, height: Double, roundness: Int): Double {
        val limit = minOf((width - 20).coerceAtLeast(0.0) / 2, (height - 14).coerceAtLeast(0.0))
        return minOf(height * .45, 32.0, limit) * roundness.coerceIn(0, 100) / 100.0
    }

    fun contentInset(width: Int, height: Int, shape: IslandShape, top: Int, bottom: Int,
                     cornerRoundness: Int = 60, squircle: Boolean = true): Float {
        val silhouette = silhouette(width, height, shape, cornerRoundness, squircle)
        var inset = 0
        for (y in top.coerceAtLeast(1)..bottom.coerceAtMost(height - 2)) {
            var left = 0; var right = width / 2
            while (left < right) {
                val middle = (left + right) / 2
                if (silhouette.contains(middle.toDouble(), y.toDouble())) right = middle else left = middle + 1
            }
            inset = maxOf(inset, left)
        }
        return inset + 4f
    }

    /** Width reserved outside the element-safe rectangle for each curved side. */
    fun frameInset(height: Double, shape: IslandShape, cornerRoundness: Int): Double {
        val h = (height - 1.0).coerceAtLeast(0.0)
        val scale = shape.roundness(cornerRoundness) / 100.0
        val radius = when (shape) {
            IslandShape.NOTCH -> minOf(h * .45, 32.0) * scale + 10.0
            IslandShape.CAPSULE -> h / 2.0
            IslandShape.SQUARE -> 0.0
            IslandShape.ROUNDED_RECTANGLE -> h / 2.0 * scale
        }
        return .5 + radius
    }

    @Synchronized
    fun silhouette(width: Int, height: Int, shape: IslandShape, cornerRoundness: Int = 60,
                   squircle: Boolean = true): Shape {
        val roundness = shape.roundness(cornerRoundness)
        val key = SilhouetteKey(width, height, shape, roundness, squircle)
        if (key == cachedKey) return cachedShape!!
        val w = (width - 1).coerceAtLeast(0).toDouble()
        val h = (height - 1).coerceAtLeast(0).toDouble()
        if (squircle || shape == IslandShape.NOTCH) {
            return cache(key, IslandOutline.body(w, h, shape == IslandShape.NOTCH, roundness))
        }
        val rounded = ContinuousCornerPath.roundedRectangle(w, h, roundness, squircle)
        return cache(key, AffineTransform.getTranslateInstance(.5, .5).createTransformedShape(rounded))
    }

    fun progressEdgeInset(width: Int, height: Int, shape: IslandShape, cornerRoundness: Int): Double =
        if (shape == IslandShape.NOTCH)
            10.5 + notchRadius(width - 1.0, height - 1.0, cornerRoundness.coerceIn(0, 100))
        else minOf(frameInset(height.toDouble(), shape, cornerRoundness), width / 2.0)

    private fun cache(key: SilhouetteKey, shape: Shape): Shape {
        cachedKey = key
        cachedShape = shape
        return shape
    }
}
