// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui

import io.github.solitaire.spwisland.core.IslandSettings
import io.github.solitaire.spwisland.core.DEFAULT_LYRIC_FONT_FAMILY
import io.github.solitaire.spwisland.core.LyricFontWeight
import io.github.solitaire.spwisland.diagnostics.IslandLog
import io.github.solitaire.spwisland.platform.SkikoRuntime
import io.github.solitaire.spwisland.platform.WindowsEngine
import javax.swing.SwingUtilities

/** One Win32 message loop per open picker. Only applying settings returns to the host UI thread. */
internal class WindowsFontPicker(
    private val apply: (String, LyricFontWeight) -> Unit,
    private val report: (Throwable) -> Unit
) : AutoCloseable {
    private var window = 0L
    private var running = false
    @Volatile private var closed = false

    private external fun runPicker(family: String, weight: Int, size: Int, preview: FontPreview)
    private external fun notifyWindow(handle: Long, close: Boolean)

    @Synchronized fun show(settings: IslandSettings) {
        if (closed) return
        if (running) {
            if (window != 0L) notifyWindow(window, false)
            return
        }
        running = true
        IslandLog.thread("SPW Island font picker") {
            try {
                WindowsEngine.ensureLoaded()
                SkikoRuntime.load()
                FontPreview(settings).use {
                    val family = settings.fontFamily.takeUnless { name -> name == DEFAULT_LYRIC_FONT_FAMILY }.orEmpty()
                    if (!closed) runPicker(family, settings.fontWeight.value, settings.fontSize, it)
                }
            } catch (error: Throwable) {
                if (!closed) report(IllegalStateException("字体窗口启动失败", error))
            } finally {
                synchronized(this) { window = 0L; running = false }
            }
        }.start()
    }

    // Called synchronously by the native loop before the first show and after confirmation.
    @Synchronized private fun opened(handle: Long): Boolean {
        window = handle
        return !closed
    }

    private fun selected(name: String, weight: Int) {
        SwingUtilities.invokeLater { if (!closed) apply(name.ifBlank { DEFAULT_LYRIC_FONT_FAMILY }, LyricFontWeight(weight)) }
    }

    @Synchronized override fun close() {
        closed = true
        if (window != 0L) notifyWindow(window, true)
    }
}
