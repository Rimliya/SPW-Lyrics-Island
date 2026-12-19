// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui

import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.ptr.IntByReference
import io.github.solitaire.spwisland.core.DEFAULT_LYRIC_FONT_FAMILY
import io.github.solitaire.spwisland.core.IslandSettings
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import io.github.solitaire.spwisland.core.LyricFontWeight
import io.github.solitaire.spwisland.platform.WindowsEngine
import java.util.Locale

internal fun checkFontPreview() {
    val settings = IslandSettings()
    val bold = checkNotNull(WindowsEngine.matchFont("Segoe UI", 700, byGlyph = false, italic = false))
    check(WindowsEngine.matchFont(bold.name, 700, byGlyph = false, italic = false) == bold)
    val font = SystemUiFont.lyric("Segoe UI", LyricFontWeight.BOLD, 22f)
    check(font.getFontName(Locale.ROOT).equals(bold.name, ignoreCase = true))
    check(WindowsEngine.matchFont("MissingFont-942e808c", 400, byGlyph = false, italic = false) == null)
    val cluster = "a\u0301"
    val fallback = checkNotNull(SystemUiFont.installedGlyphFallback(cluster, font))
    check(fallback.canDisplayUpTo(cluster) == -1)
    check(WindowsEngine.matchFont("\uDBFF\uDFFF", 400, byGlyph = true, italic = false) == null)
    fun FontPreview.frame(weight: Int = 400, translation: String = "一闪一闪亮晶晶", dpi: Int = 96): ByteArray {
        val w = 560 * dpi / 96
        val h = 160 * dpi / 96
        val pixels = render("", weight, "Twinkle, twinkle, little star", translation, w, h, dpi)
        check(pixels.size == w * h * 4)
        check((3 until pixels.size step 4).any { pixels[it].toInt() != 0 })
        return pixels
    }
    val initial = FontPreview(settings).use { preview ->
        val frame = preview.frame()
        check(!frame.contentEquals(preview.frame(translation = "")))
        check(!frame.contentEquals(preview.frame(weight = 700)))
        preview.frame(dpi = 144)
        frame
    }
    FontPreview(settings).use { check(initial.contentEquals(it.frame())) }
    println("DirectWrite font selection, cluster fallback and offline preview checks passed")
}

/** Exercise the real picker without saving any user preferences. Send input only to our test JVM. */
internal fun checkNativeFontPicker() {
    val api = User32.INSTANCE
    val results = LinkedBlockingQueue<Pair<String, LyricFontWeight>>()
    val errors = LinkedBlockingQueue<Throwable>()
    val picker = WindowsFontPicker({ name, weight -> results.add(name to weight) }, { errors.add(it) })
    picker.use {
        val settings = IslandSettings(fontFamily = DEFAULT_LYRIC_FONT_FAMILY, fontWeight = LyricFontWeight.BOLD)
        picker.show(settings)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12)
        val owner = IntByReference()
        while (true) {
            check(errors.isEmpty()) { errors.toString() }
            check(System.nanoTime() < deadline) { "Picker failed to open" }
            val hwnd = api.FindWindow("SpwIslandFontPicker", null)
            if (hwnd != null && api.IsWindowVisible(hwnd)) {
                api.GetWindowThreadProcessId(hwnd, owner)
                check(owner.value.toLong() == ProcessHandle.current().pid())
                api.PostMessage(hwnd, 0x0100, WinDef.WPARAM(13L), WinDef.LPARAM(0L)) // WM_KEYDOWN, VK_RETURN
                break
            }
            Thread.sleep(25)
        }
        check(results.poll(6, TimeUnit.SECONDS) == (DEFAULT_LYRIC_FONT_FAMILY to LyricFontWeight.BOLD))
        check(errors.isEmpty() && results.isEmpty())
    }
    println("Native font picker, bundled PingFang identity and bold weight passed")
}
