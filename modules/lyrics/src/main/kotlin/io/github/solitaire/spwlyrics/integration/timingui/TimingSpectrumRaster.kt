package io.github.solitaire.spwlyrics.integration.timingui

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import io.github.solitaire.spwlyrics.domain.TimingSpectrum
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt

private val spectrumPalette = IntArray(256).also { palette ->
    val stops = intArrayOf(0x080D24, 0x244ECC, 0x22E2D0, 0xEFFFF9)
    for (level in palette.indices) {
        val scaled = level / 255f * 3
        val stop = scaled.toInt().coerceAtMost(2)
        val fraction = scaled - stop
        var argb = 0xFF000000.toInt()
        for (shift in 0..16 step 8) {
            val first = stops[stop] shr shift and 255
            val last = stops[stop + 1] shr shift and 255
            argb = argb or ((first + (last - first) * fraction).toInt() shl shift)
        }
        palette[level] = argb
    }
}

internal fun spectrumBitmap(data: TimingSpectrum): ImageBitmap {
    // AWT pixels can cross the plugin class loader boundary. Host Compose owns the Skia bitmap.
    val raster = BufferedImage(data.columns, data.bands, BufferedImage.TYPE_INT_ARGB)
    val pixels = (raster.raster.dataBuffer as DataBufferInt).data
    data.levels.forEachIndexed { i, level -> pixels[i] = spectrumPalette[level.toInt() and 255] }
    return raster.toComposeImageBitmap()
}
