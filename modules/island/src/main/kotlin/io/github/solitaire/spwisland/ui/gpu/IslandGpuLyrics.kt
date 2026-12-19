// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui.gpu

import io.github.solitaire.spwisland.core.*
import io.github.solitaire.spwisland.longtone.LongToneAnalysis
import io.github.solitaire.spwisland.ui.*
import org.jetbrains.skia.*
import java.awt.Color

/** Draws cached native glyph paths directly, sharing the existing timing and font shaping. */
internal class IslandGpuLyrics(private val resources: IslandGpuResources) {
    val adaptiveContrast = IslandLyricContrast()
    private val motion by lazy { LyricMotionBatch() }
    private val placementCache = LyricTextPlacement()
    private val hsb = FloatArray(3)

    fun rows(canvas: Canvas, frame: IslandGpuFrame, width: Float, height: Float, inset: Float) {
        IslandLyricPresentation.rows(frame.lyrics, frame.previousLyrics, height, frame.transition, frame.settings.fontSize).forEach { pose ->
            val snapshot = if (pose.previous) frame.outgoing ?: return@forEach else frame.snapshot
            val block = pose.layout.block
            val palette = IslandPalette.from(frame.settings, snapshot.metadata.coverRgb, snapshot.metadata.cover)
            val time = snapshot.positionMs + frame.settings.offsetMs
            canvas.scoped {
                canvas.clipRect(Rect.makeXYWH(inset - 8, 2f, width - inset * 2 + 16, height - 4f), ClipMode.INTERSECT, true)
                canvas.translate(width / 2, height / 2 + pose.offset.toFloat())
                canvas.scale(pose.scale.toFloat(), pose.scale.toFloat()); canvas.translate(-width / 2, -height / 2)
                line(canvas, block.shapedMain, block.main, block.timedWords,
                    if (block.timedWords.isNotEmpty()) time else (time - (block.line?.startMs ?: 0)).coerceAtLeast(0),
                    inset, pose.layout.mainBaseline, width - inset * 2, block.mainFont.size2D,
                    frame.settings.karaoke, frame.settings.performance.detailedKaraoke,
                    palette.colors(palette.lyric, frame.nativeBlur), pose.opacity, frame.longTones, adaptive = true,
                    allowLongTone = block.allowLongTone, alignment = frame.settings.textAlignment,
                    outlineStyle = frame.settings.outlineStyle)
                block.shapedSub?.let { shaped -> line(canvas, shaped, block.sub.orEmpty(), emptyList(),
                    (time - (block.line?.startMs ?: 0)).coerceAtLeast(0), inset, pose.layout.subBaseline,
                    width - inset * 2, block.subFont.size2D, false, false,
                    palette.colors(palette.theme.translation, frame.nativeBlur), pose.opacity, frame.longTones, adaptive = true,
                    alignment = frame.settings.textAlignment, outlineStyle = frame.settings.outlineStyle) }
            }
        }
    }

    fun line(canvas: Canvas, shaped: ShapedText, text: String, words: List<Word>, time: Long,
             x: Float, baseline: Float, available: Float, size: Float, karaoke: Boolean, detailed: Boolean,
             colors: LyricColors, alpha: Float, longTones: LongToneAnalysis? = null,
             adaptive: Boolean = false, allowLongTone: Boolean = true,
             alignment: IslandTextAlignment = IslandTextAlignment.CENTER,
             outlineStyle: LyricOutlineStyle = LyricOutlineStyle.HARD) {
        if (text.isEmpty() || available <= 0) return
        val color = colors.text.rgb
        val adaptiveLine = adaptive && adaptiveContrast.active
        val placement = placementCache.calculate(shaped, text, words, time, x, available, karaoke, detailed, alignment)
        canvas.scoped {
            canvas.clipRect(Rect.makeXYWH(x - size * .16f, baseline - shaped.layout.ascent - size * .3f,
                available + size * .32f, shaped.layout.ascent + shaped.layout.descent + size * .6f), ClipMode.INTERSECT, true)
            canvas.translate(placement.origin, baseline)
            if (adaptiveLine) adaptiveContrast.prepareLine(canvas,
                maxOf(shaped.left, x - placement.origin), minOf(shaped.right, x + available - placement.origin),
                shaped.layout.ascent, shaped.layout.descent, color)
            when {
                !karaoke || words.isEmpty() -> {
                    val path = resources.path(shaped.outline)
                    val paint = resources.fill(color, alpha)
                    outline(canvas, path, size, colors.outline, alpha, adaptiveLine, outlineStyle)
                    canvas.drawPath(path, paint)
                }
                placement.lightweight -> {
                    val path = resources.path(shaped.outline)
                    outline(canvas, path, size, colors.outline, alpha, adaptiveLine, outlineStyle)
                    canvas.drawPath(path, resources.fill(colors.dim.rgb, alpha))
                    val width = if (shaped.layout.isLeftToRight) placement.boundary - shaped.left else shaped.right - placement.boundary
                    if (width > 0) {
                        val start = if (shaped.layout.isLeftToRight) shaped.left else placement.boundary
                        canvas.clipRect(Rect.makeXYWH(start, -shaped.layout.ascent, width, shaped.layout.ascent + shaped.layout.descent), ClipMode.INTERSECT, true)
                        canvas.drawPath(path, resources.fill(color, alpha))
                    }
                }
                placement.geometry == null -> timed(canvas, shaped, words, time, size, colors, alpha, adaptiveLine,
                    x - placement.origin - size * .16f, x - placement.origin + available + size * .16f, outlineStyle)
                else -> words(canvas, shaped, words, placement.geometry, time, size, colors, alpha,
                    longTones.takeIf { allowLongTone }, adaptiveLine, x - placement.origin - size * .16f,
                    x - placement.origin + available + size * .16f, outlineStyle)
            }
        }
    }

    private fun words(canvas: Canvas, shaped: ShapedText, words: List<Word>, geometry: List<WordGeometry.Cell>,
                      time: Long, size: Float, colors: LyricColors, alpha: Float,
                      longTones: LongToneAnalysis?, adaptive: Boolean, left: Float, right: Float, outlineStyle: LyricOutlineStyle) {
        val batch = motion
        batch.sample(words, geometry, longTones?.forWords(words), time)
        val run = resources.glyphRun(geometry)
        val shader = if (adaptive) adaptiveContrast.lineShader else null
        val outline = if (shader != null) layers(size, IslandTheme.DARK.outline, alpha, LyricOutlineStyle.HARD)
            else colors.outline?.let { layers(size, it, alpha, outlineStyle) }
        val color = colors.text
        Color.RGBtoHSB(color.red, color.green, color.blue, hsb)
        val tint = Color.HSBtoRGB(hsb[0], minOf(hsb[1], .18f), 1f)
        if (shader != null) outline?.first()?.shader = shader
        try {
            NativeDraw.glyphs(canvas, resources.brushes, run.paths, run.layout, batch.input, batch.poses, words.size,
                time, size, left, right, shaped.layout.isLeftToRight, color.rgb, colors.dim.rgb, tint, alpha,
                outline, null, null)
        } finally {
            if (shader != null) outline?.first()?.shader = null
        }
    }

    private fun timed(canvas: Canvas, shaped: ShapedText, words: List<Word>, time: Long, size: Float,
                      colors: LyricColors, alpha: Float, adaptive: Boolean, left: Float, right: Float, outlineStyle: LyricOutlineStyle) {
        val source = resources.path(shaped.outline)
        outline(canvas, source, size, colors.outline, alpha, adaptive, outlineStyle)
        var first = 0
        var start = 0
        while (first < words.size) {
            val run = resources.timedRun(shaped, words, first, start)
            NativeDraw.glyphs(canvas, resources.brushes, run.paths, run.bounds, run.timings, null, run.count,
                time, size, left, right, shaped.layout.isLeftToRight, colors.text.rgb, colors.dim.rgb, 0, alpha,
                null, source, run.ink)
            first += run.count
            start = run.end
        }
    }

    private fun outline(canvas: Canvas, path: Path, size: Float, color: Color?, alpha: Float,
                        adaptive: Boolean, style: LyricOutlineStyle) {
        if (adaptive && adaptiveContrast.draw(canvas, path,
                resources.stroke(IslandTheme.DARK.outline.rgb, (size * .09f).coerceAtLeast(1.5f), alpha))) return
        if (color != null) for (paint in layers(size, color, alpha, style)) canvas.drawPath(path, paint)
    }

    /** Keep the same outside-in stroke order in whole-line and native per-glyph drawing. */
    private fun layers(size: Float, color: Color, alpha: Float, style: LyricOutlineStyle): Array<Paint> {
        val edge = (size * .09f).coerceAtLeast(1.5f)
        val paints = resources.outlines.getValue(style)
        val rgb = color.rgb or (255 shl 24)
        for ((index, paint) in paints.withIndex()) {
            paint.color = rgb
            val opacity = when (style) {
                LyricOutlineStyle.HARD -> {
                    paint.strokeWidth = edge
                    color.alpha
                }
                LyricOutlineStyle.GRADIENT -> {
                    paint.strokeWidth = edge * GRADIENT_LAYERS[index]
                    GRADIENT_ALPHAS[index]
                }
                LyricOutlineStyle.DISSOLVE -> {
                    val layer = paints.lastIndex - index
                    paint.pathEffect = resources.dissolveDash(size, layer)
                    paint.strokeWidth = edge * DISSOLVE_LAYERS[layer]
                    DISSOLVE_ALPHAS[layer]
                }
            }
            paint.setAlphaf(opacity / 255f * alpha)
        }
        return paints
    }

    companion object {
        private val GRADIENT_LAYERS = floatArrayOf(3.2f, 2.1f, 1f)
        private val GRADIENT_ALPHAS = intArrayOf(38, 86, 186)
        private val DISSOLVE_LAYERS = floatArrayOf(.9f, 1.5f, 2.2f, 3.0f, 3.9f)
        private val DISSOLVE_ALPHAS = intArrayOf(24, 34, 44, 36, 18)
    }
}
