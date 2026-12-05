package io.github.solitaire.spwlyrics.integration.timingui

import androidx.compose.ui.graphics.ImageBitmap
import io.github.solitaire.spwlyrics.domain.TimingSpectrum
import java.net.URLClassLoader
import kotlin.test.Test
import kotlin.test.assertContentEquals

class TimingSpectrumRasterTest {
    @Test fun hostComposeCanReadPixelsCreatedByThePlugin() {
        val data = TimingSpectrum(0, 1000, 2, 2, byteArrayOf(0, 85, 170.toByte(), 255.toByte()), floatArrayOf())
        val rasterClass = "io.github.solitaire.spwlyrics.integration.timingui.TimingSpectrumRasterKt"
        val parent = javaClass.classLoader
        val location = TimingSpectrum::class.java.protectionDomain.codeSource.location
        // PF4J loads the plugin's Skia classes independently of the host Compose runtime.
        val plugin = object : URLClassLoader(arrayOf(location), parent) {
            override fun loadClass(name: String, resolve: Boolean): Class<*> = when {
                name == rasterClass -> findLoadedClass(name) ?: findClass(name)
                name.startsWith("org.jetbrains.skia.") -> error("Private Skia type on the host UI path: $name")
                else -> super.loadClass(name, resolve)
            }
        }
        plugin.use {
            val render = it.loadClass(rasterClass).getMethod("spectrumBitmap", TimingSpectrum::class.java)
            val image = render.invoke(null, data) as ImageBitmap
            val pixels = IntArray(4)
            image.readPixels(pixels)
            assertContentEquals(
                intArrayOf(0xFF080D24.toInt(), 0xFF244ECC.toInt(), 0xFF22E2D0.toInt(), 0xFFEFFFF9.toInt()),
                pixels,
            )
        }
    }
}
