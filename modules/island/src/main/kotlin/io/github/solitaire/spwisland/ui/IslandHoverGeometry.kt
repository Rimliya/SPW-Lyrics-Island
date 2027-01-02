// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui

import io.github.solitaire.spwisland.core.IslandShape
import java.awt.Shape
import java.awt.Insets
import java.awt.geom.AffineTransform
import kotlin.math.ceil

/** Maps visibility motion to a sticky notch or a centred body, without scaling content. */
internal object IslandHoverGeometry {
    data class MaskKey(val width: Int, val height: Int, val shape: IslandShape, val squircle: Boolean, val roundness: Int,
                       val reveal: Double, val prewarm: Boolean, val controls: ControlIsland?, val inset: Double = 0.0)
    data class Frame(val shape: Shape, val lyrics: Shape, val maskKey: MaskKey, val opacity: Double,
                     val contentOpacity: Double, val contentOffsetY: Double)

    fun frame(width: Int, height: Int, shape: IslandShape, roundness: Int, squircle: Boolean,
              pose: IslandHoverMotion.Pose, previous: Frame? = null, controls: ControlIsland? = null,
              inset: Double = 0.0): Frame {
        val reveal = pose.reveal
        val w = (width - 1.0).coerceAtLeast(0.0)
        val h = (height - 1.0).coerceAtLeast(0.0)
        val notch = shape == IslandShape.NOTCH
        val prewarm = reveal == 0.0 && pose.animating
        if (previous != null) {
            val last = previous.maskKey
            if (last.width == width && last.height == height && last.shape == shape && last.squircle == squircle &&
                last.roundness == roundness && last.reveal == reveal && last.prewarm == prewarm &&
                last.controls == controls && last.inset == inset) return previous
        }
        val key = MaskKey(width, height, shape, squircle, roundness, reveal, prewarm, controls, inset)
        val body = if (inset > 0.0 && reveal == 1.0 && controls == null) {
            val top = if (notch) 0.0 else inset
            val innerWidth = (w - 2 * inset).coerceAtLeast(0.0)
            val innerHeight = (h - top - inset).coerceAtLeast(0.0)
            val contour = if (notch || squircle)
                IslandOutline.body(innerWidth, innerHeight, notch, shape.roundness(roundness))
            else AffineTransform.getTranslateInstance(.5, .5).createTransformedShape(
                ContinuousCornerPath.roundedRectangle(innerWidth, innerHeight, shape.roundness(roundness), false))
            AffineTransform.getTranslateInstance(inset, top).createTransformedShape(contour)
        } else if (reveal == 1.0 || prewarm) IslandGeometry.silhouette(width, height, shape, roundness, squircle)
            else if (notch || squircle) IslandOutline.body(w, h, notch, shape.roundness(roundness), reveal)
            else revealShape(w, h, shape, roundness, squircle, reveal)
        val lyrics = if (controls == null || controls.main.x == 0 && controls.main.y == 0) body
            else AffineTransform.getTranslateInstance(controls.main.x.toDouble(), controls.main.y.toDouble())
                .createTransformedShape(body)
        val combined = if (controls == null) lyrics else ControlIslandShape.combine(lyrics, controls, shape.roundness(roundness), squircle)
        return Frame(combined, lyrics, key,
            smooth(reveal / .08), smooth((reveal - .62) / .38),
            if (notch) (reveal - 1.0) * h * .35 else 0.0)
    }

    /** Reserve both the spreading attachment and the reveal crest before the animation starts. */
    fun padding(width: Int, height: Int, notch: Boolean): Insets {
        val spread = if (notch) IslandGeometry.attachmentSpread(width.toDouble(), height.toDouble()) else 0.0
        val horizontal = ceil(maxOf(spread, width * .04) + 2.0).toInt()
        val bottom = if (notch) ceil(height * .06 + 2.0).toInt() else 2
        return Insets(if (notch) 0 else 2, horizontal, bottom, horizontal)
    }

    private fun revealShape(width: Double, height: Double, shape: IslandShape, roundness: Int,
                            squircle: Boolean, reveal: Double): Shape {
        val diameter = minOf(width, height)
        val circle = smooth(reveal / CIRCLE_PHASE)
        val elongation = ((reveal - CIRCLE_PHASE) / (1.0 - CIRCLE_PHASE)).coerceAtLeast(0.0)
        // Zero slope at the circle joins the two phases; the unit slope at full width carries the crest.
        val stretch = if (elongation <= 1.0) elongation * elongation * (2.0 - elongation) else elongation
        val actualHeight = diameter * circle + (height - diameter) * stretch.coerceAtMost(1.0)
        val actualWidth = diameter * circle + (width - diameter) * stretch
        val target = shape.roundness(roundness).toDouble()
        val corner = 100.0 + (target - 100.0) * smooth(elongation)
        val body = ContinuousCornerPath.roundedRectangle(actualWidth, actualHeight, corner, squircle)
        return AffineTransform.getTranslateInstance(
            .5 + (width - actualWidth) / 2.0, .5 + (height - actualHeight) / 2.0
        ).createTransformedShape(body)
    }

    private fun smooth(value: Double): Double = value.coerceIn(0.0, 1.0).let { it * it * (3.0 - 2.0 * it) }
    private const val CIRCLE_PHASE = .38
}
