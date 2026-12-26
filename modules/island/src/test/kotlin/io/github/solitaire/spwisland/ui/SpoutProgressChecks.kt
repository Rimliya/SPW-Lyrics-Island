// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui

import com.sun.jna.Memory
import com.sun.jna.Pointer
import io.github.solitaire.spwisland.core.*
import io.github.solitaire.spwisland.ui.gpu.IslandGpuScene
import io.github.solitaire.spwisland.ui.gpu.scoped
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface

/** Compare the optimized Spout raster with an unclipped material rendered on the same CPU surface. */
internal fun checkSpoutProgress(settings: IslandSettings, snapshot: PlaybackSnapshot, levels: FloatArray) {
    val presentation = SpoutPresentation()
    val painter = SkiaSpoutPainter()
    val full = IslandGpuScene(spout = false)
    try {
        val dimensions = listOf(353 to 293, 819 to 293, 1280 to 293, 1280 to 512)
        for ((index, dimensionsForCase) in dimensions.withIndex()) {
            val (width, height) = dimensionsForCase
            val size = width * height
            Memory(size * 4L).use { pixels ->
                Memory(size * 4L).use { reference ->
                    val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
                    Surface.makeRasterDirect(info, Pointer.nativeValue(reference), width * 4).use { surface ->
                        for (shape in IslandShape.entries) {
                            val base = settings.copy(
                                spout = settings.spout.copy(width = width, height = height),
                                fixedWidth = true, maxWidth = 624, karaoke = false,
                                backgroundProgress = BackgroundProgressMode.FILL,
                                backgroundMaterial = BackgroundMaterial.FLOWING_LIGHT,
                                shape = shape, squircle = index != 1, opacity = listOf(35, 72, 96, 45)[index],
                                flowSpeed = 0 // Freeze the light positions for an exact comparison.
                            )
                            // At 2x with an even canvas, straight edges land exactly on device pixels.
                            val config = if (height == 512) base.copy(maxWidth = 470, cornerRoundness = 0,
                                squircle = false, heightMode = IslandHeightMode.FIXED, fixedHeight = 81) else base
                            val advance = presentation.advance(config, snapshot, levels, 1.0, false)
                            presentation.awaitLyricsPreparation()
                            for (position in listOf(0L, 3_600L, 6_013L, 9_672L, 12_000L)) {
                                val frame = advance.scene.copy(snapshot = snapshot.copy(positionMs = position),
                                    progressMode = BackgroundProgressMode.FILL,
                                    progressOpacity = if (position == 6_013L) .37 else 1.0)
                                val scale = advance.scale
                                painter.paint(pixels, width, height, SpoutAdvance(frame, scale, null))
                                val canvas = surface.canvas
                                canvas.clear(0)
                                canvas.scoped {
                                    canvas.translate(((width - frame.width * scale) / 2).toFloat(),
                                        ((height - frame.height * scale) / 2).toFloat())
                                    canvas.scale(scale.toFloat(), scale.toFloat())
                                    full.paint(canvas, frame, frame.hoverGeometry())
                                }
                                surface.flush()
                                check(pixels.getIntArray(0, size).contentEquals(reference.getIntArray(0, size))) {
                                    "Progress fill changed pixels at ${width}x$height, $shape, $position"
                                }
                            }
                        }
                    }
                }
                painter.reset()
            }
        }
    } finally {
        painter.close(); full.close(); presentation.close()
    }
}
