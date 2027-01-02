// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui.gpu

import io.github.solitaire.spwisland.core.*
import io.github.solitaire.spwisland.diagnostics.IslandLog
import io.github.solitaire.spwisland.ui.*
import org.jetbrains.skia.*
import java.awt.Color
import kotlin.math.*
import io.github.solitaire.spwisland.platform.WindowsDesktopBackdrop

internal class IslandGpuBackground(private val resources: IslandGpuResources,
                                   private val spout: Boolean = false,
                                   private val nanoTime: () -> Long = System::nanoTime) : AutoCloseable {
    private val glass = IslandLiquidGlass()
    private val trackEdge = ProgressEdge()
    private val playedEdge = ProgressEdge()
    private var flow: IslandArtworkFlow? = null
    var flowFailure: String? = null
        private set
    val glassFailure get() = glass.failure
    val materialShader get() = glass.materialShader
    var waitingForCrop = false
        private set

    fun draw(canvas: Canvas, frame: IslandGpuFrame, shape: IslandHoverGeometry.Frame, palette: IslandPalette,
             backdrop: WindowsDesktopBackdrop.Sample?, context: DirectContext?): Boolean {
        val path = resources.path(shape.shape)
        val duration = frame.snapshot.metadata.durationMs
        val progress = if (duration > 0) (frame.snapshot.positionMs.toDouble() / duration).coerceIn(0.0, 1.0) else 0.0
        val attempted = frame.settings.desktopBackdrop == IslandBackgroundStyle.LIQUID_GLASS && backdrop != null
        val fill = frame.progressMode == BackgroundProgressMode.FILL && frame.snapshot.track != null &&
            frame.snapshot.status != PlaybackStatus.IDLE && frame.settings.performance.renderBackgroundProgress
        val key = shape.maskKey
        val left = frame.controlIsland?.main?.x ?: 0
        val panelProgress = (left + key.width * progress) / frame.width
        val liquid = attempted && glass.draw(canvas, path, shape.shape, key,
            (minOf(key.width, key.height) - 1f).coerceAtLeast(1f), checkNotNull(backdrop), frame.settings.opacity,
            panelProgress.toFloat(), if (fill) frame.progressOpacity.toFloat() else 0f, frame.width, context = context)
        waitingForCrop = attempted && !liquid && glass.failure == null
        val flowing = drawFlow(canvas, frame, path, if (fill) progress.toFloat() else 0f)
        drawMaterial(canvas, frame, shape, palette, path, progress, liquid || flowing, replace = attempted && !liquid)
        if (!liquid && !frame.nativeBlur) canvas.drawPath(path, resources.stroke(palette.theme.border.rgb, 1f))
        return liquid
    }

    fun drawHighlight(canvas: Canvas, shape: IslandHoverGeometry.Frame) =
        glass.drawHighlight(canvas, resources.path(shape.shape))

    private fun drawFlow(canvas: Canvas, frame: IslandGpuFrame, path: Path, fill: Float): Boolean {
        if (!frame.settings.animateArtworkFlow) {
            flow?.close()
            flow = null
            flowFailure = null
            return false
        }
        if (flowFailure != null) return false
        return try {
            val renderer = flow ?: IslandArtworkFlow(resources, spout).also { flow = it }
            renderer.draw(canvas, path, frame, fill, nanoTime())
            true
        } catch (error: Throwable) {
            flowFailure = error.message ?: error.javaClass.simpleName
            flow?.close()
            flow = null
            IslandLog.failure("rendering", "flow.static_fallback", error)
            false
        }
    }

    private fun drawMaterial(canvas: Canvas, frame: IslandGpuFrame, shape: IslandHoverGeometry.Frame,
                             palette: IslandPalette, path: Path, progress: Double, materialDrawn: Boolean,
                             replace: Boolean = false) {
        // The desktop is already blurred below our transparent canvas. Only tint the foreground.
        val alpha = if (frame.nativeBlur) (frame.settings.opacity * .5f * 255 / 100).roundToInt()
            else frame.settings.opacity * 255 / 100
        val background = if (frame.nativeBlur) Color.BLACK else palette.background
        val base = background.rgb and 0xffffff
        val showProgress = progress > 0 && frame.snapshot.track != null && frame.snapshot.status != PlaybackStatus.IDLE &&
            frame.settings.performance.renderBackgroundProgress && frame.progressOpacity > 0
        val fill = showProgress && !materialDrawn && frame.progressMode == BackgroundProgressMode.FILL
        if (!materialDrawn) {
            if (frame.settings.backgroundStyle == IslandBackgroundStyle.CLASSIC) {
                val covered = if (spout && fill && progress >= .30 && frame.controlIsland == null &&
                    frame.settings.backgroundMaterial == BackgroundMaterial.FLOWING_LIGHT)
                    coveredInterior(canvas, shape, progress) else null
                if (covered == null) classic(canvas, frame, palette, path, alpha, replace)
                else canvas.scoped {
                    canvas.clipRect(covered, ClipMode.DIFFERENCE, false)
                    classic(canvas, frame, palette, path, alpha, replace)
                }
            } else canvas.drawPath(path, resources.fill(base or (alpha shl 24),
                blend = if (replace) BlendMode.SRC else BlendMode.SRC_OVER))
        }
        val main = shape.maskKey
        val left = frame.controlIsland?.main?.x ?: 0
        if (fill) canvas.scoped {
            canvas.clipRect(Rect.makeXYWH(left.toFloat(), (frame.controlIsland?.main?.y ?: 0).toFloat(),
                (main.width * progress).toFloat(), main.height.toFloat()), ClipMode.INTERSECT, true)
            val rgb = palette.progressFillRgb(alpha, frame.progressOpacity, background)
            canvas.drawPath(path, resources.fill(rgb, blend = BlendMode.SRC))
        }
        // SRC fill replaces the base tint. Draw the rim above it, but below the progress line.
        if (frame.nativeBlur) resources.blurBorder(canvas, path)
        if (showProgress && frame.progressMode == BackgroundProgressMode.TOP_LINE) {
            val inset = IslandGeometry.progressEdgeInset(main.width, main.height, frame.settings.shape, frame.settings.cornerRoundness)
            val start = left + inset.coerceAtLeast(2.0).toFloat()
            val end = (left + main.width - inset).coerceAtLeast(start.toDouble()).toFloat()
            val y = if (frame.settings.notch) shape.lyrics.bounds2D.maxY - .75 else shape.lyrics.bounds2D.minY + .75
            trackEdge.draw(canvas, start, end, end, y.toFloat(), palette.lyric.rgb,
                (42 * frame.progressOpacity).roundToInt())
            playedEdge.draw(canvas, start, end, start + (end - start) * progress.toFloat(), y.toFloat(), palette.lyric.rgb,
                (palette.lyric.alpha * frame.progressOpacity).roundToInt())
        }
    }

    /**
     * SRC replaces the tint underneath the progress fill, including its alpha. Skip the
     * overlapping light circles only where both the silhouette and fill have full coverage.
     * Keep the rounded sides and an antialiasing margin around every edge.
     */
    private fun coveredInterior(canvas: Canvas, shape: IslandHoverGeometry.Frame, progress: Double): Rect? {
        val key = shape.maskKey
        // A rectangular clip can use Skia's integer fast path. Subtracting a hole
        // changes its blend rounding even outside the hole. Keep that path intact.
        if (key.shape.roundness(key.roundness) == 0) return null
        val scale = canvas.localToDeviceAsMatrix33.mat[0] // Spout uses a uniform, axis-aligned scale.
        if (scale < .5f) return null
        val width = key.width
        val height = key.height
        val margin = 1f + 3f / scale
        val left = height * .5f + margin
        val right = minOf(width - left, (width * progress).toFloat() - margin)
        if (right <= left || height <= 2 * margin) return null
        if (!shape.shape.contains((left - margin).toDouble(), margin * .5,
                (right - left + 2 * margin).toDouble(), (height - margin).toDouble())) return null
        return Rect.makeLTRB(left, margin, right, height - margin)
    }

    override fun close() {
        trackEdge.close()
        playedEdge.close()
        flow?.close()
        flow = null
        glass.close()
    }

    private fun classic(canvas: Canvas, frame: IslandGpuFrame, palette: IslandPalette, path: Path,
                        alpha: Int, replace: Boolean) {
        val blend = if (replace) BlendMode.SRC else BlendMode.SRC_OVER
        when (frame.settings.backgroundMaterial) {
            BackgroundMaterial.SOLID ->
                canvas.drawPath(path, resources.fill((palette.background.rgb and 0xffffff) or (alpha shl 24), blend = blend))
            BackgroundMaterial.LINEAR_GRADIENT -> {
                val start = IslandVisualColors.parseHex(frame.settings.gradientStartColor)
                    ?: IslandVisualColors.shade(palette.background, 1.45)
                val end = IslandVisualColors.parseHex(frame.settings.gradientEndColor) ?: palette.spectrum
                val angle = Math.toRadians(frame.settings.gradientAngle.toDouble())
                val dx = cos(angle).toFloat()
                val dy = sin(angle).toFloat()
                val half = (abs(dx) * frame.width + abs(dy) * frame.height) / 2f
                val cx = frame.width / 2f
                val cy = frame.height / 2f
                val paint = resources.linearGradient(cx - dx * half, cy - dy * half,
                    cx + dx * half, cy + dy * half,
                    intArrayOf(IslandVisualColors.argb(IslandVisualColors.withAlpha(start, alpha)),
                        IslandVisualColors.argb(IslandVisualColors.withAlpha(end, alpha))),
                    floatArrayOf(0f, 1f), blend = blend)
                canvas.drawPath(path, paint)
            }
            BackgroundMaterial.FLOWING_LIGHT -> {
                canvas.drawPath(path, resources.fill((palette.background.rgb and 0xffffff) or (alpha shl 24), blend = blend))
                val accents = IslandVisualColors.accents(palette)
                val seconds = System.currentTimeMillis() / 1000.0 * frame.settings.flowSpeed / 100.0
                val radius = max(frame.width, frame.height) * .62f
                for (index in accents.indices) {
                    val phase = index * 1.37
                    val cx = frame.width * (.15f + .18f * index) + sin(seconds * .32 + phase).toFloat() * frame.width * .16f
                    val cy = frame.height * .5f + cos(seconds * .27 + phase * 1.7).toFloat() * frame.height * .42f
                    val color = accents[index % accents.size]
                    for (layer in 0 until 7) {
                        val scale = 1.0 - layer * .12
                        val fade = ((layer + 1) * 4).coerceAtMost(30) * frame.settings.opacity / 100
                        if (fade > 0) canvas.drawCircle(cx, cy, radius * scale.toFloat(),
                            resources.fill(IslandVisualColors.argb(IslandVisualColors.withAlpha(color, fade))))
                    }
                }
            }
            BackgroundMaterial.COVER_MOSAIC -> {
                canvas.drawPath(path, resources.fill((palette.background.rgb and 0xffffff) or (alpha shl 24), blend = blend))
                val cover = frame.snapshot.metadata.cover
                if (cover != null) {
                    val source = minOf(cover.width, cover.height).toFloat()
                    canvas.drawImageRect(resources.cover(cover),
                        Rect.makeXYWH((cover.width - source) / 2, (cover.height - source) / 2, source, source),
                        Rect.makeWH(frame.width.toFloat(), frame.height.toFloat()), SamplingMode.LINEAR,
                        resources.fill(0xffffffff.toInt(), frame.settings.opacity / 180f), true)
                    canvas.drawPath(path, resources.fill(
                        ((frame.settings.opacity * 110 / 100) shl 24) or 0x040509))
                }
                val accents = IslandVisualColors.accents(palette)
                val block = frame.settings.mosaicBlock.coerceIn(4, 64)
                val blockAlpha = 34 * frame.settings.opacity / 100
                var y = 0
                var row = 0
                while (y < frame.height) {
                    var x = 0
                    var column = 0
                    while (x < frame.width) {
                        val color = accents[(row * 7 + column * 3) % accents.size]
                        canvas.drawRect(Rect.makeXYWH(x.toFloat(), y.toFloat(), block.toFloat(), block.toFloat()),
                            resources.fill(IslandVisualColors.argb(IslandVisualColors.withAlpha(color, blockAlpha))))
                        x += block
                        column++
                    }
                    y += block
                    row++
                }
            }
        }
    }

    // Playback moves the cap, but both gradients span the entire track.
    private class ProgressEdge : AutoCloseable {
        private var paint: Paint? = null
        private var lastStart = Float.NaN
        private var lastEnd = Float.NaN
        private var lastColor = 0

        fun draw(canvas: Canvas, start: Float, end: Float, filled: Float, y: Float, color: Int, alpha: Int) {
            val brush = paint ?: Paint().apply { isAntiAlias = true }.also { paint = it }
            val argb = (color and 0xffffff) or (alpha shl 24)
            if (start != lastStart || end != lastEnd || argb != lastColor) {
                val red = (color ushr 16 and 255) / 255f
                val green = (color ushr 8 and 255) / 255f
                val blue = (color and 255) / 255f
                val clear = Color4f(red, green, blue, 0f)
                val solid = Color4f(red, green, blue, alpha / 255f)
                val stops = Gradient.Colors(arrayOf(clear, solid, solid, clear),
                    floatArrayOf(0f, .06f, .94f, 1f), FilterTileMode.CLAMP)
                Shader.makeLinearGradient(start, 0f, end, 0f, Gradient(stops)).use { brush.shader = it }
                lastStart = start
                lastEnd = end
                lastColor = argb
            }
            canvas.drawRRect(RRect.makeXYWH(start - .75f, y - .75f, filled - start + 1.5f, 1.5f, .75f), brush)
        }

        override fun close() {
            paint?.close()
            paint = null
            lastStart = Float.NaN
        }
    }
}
