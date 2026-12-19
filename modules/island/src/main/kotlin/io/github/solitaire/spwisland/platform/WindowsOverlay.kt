// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.platform

import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import java.awt.Window

/** State flags shared with native/engine/Overlay.cpp. Only the AWT handle lookup needs JNA. */
internal object NativeOverlay {
    init { WindowsEngine.ensureLoaded() }

    const val TOPMOST = 2
    const val VISIBLE = 4
    const val MINIMIZED = 8
    const val LAYERED = 16
    const val TRANSPARENT = 32
    const val HAS_BOUNDS = 64

    external fun topmostState(window: Long, changed: Boolean, result: IntArray)
    external fun clickThrough(window: Long, enabled: Boolean): Int
    external fun fullscreen(window: Long): Boolean
    external fun snapshot(window: Long, names: Array<String?>): IntArray
}

/** Windows-only capabilities. All access is from the Swing event thread. */
class WindowsOverlay {
    companion object {
        private const val ERROR_INVALID_WINDOW_HANDLE = 1400
        // Int overloads zero-extend -1 on x64, producing an invalid HWND instead of HWND_TOPMOST.
        private val HWND_TOPMOST = HWND(Pointer.createConstant(-1L))
        private val HWND_NOTOPMOST = HWND(Pointer.createConstant(-2L))
    }
    private val user32 = if (Platform.isWindows()) User32.INSTANCE else null
    private var lastTopmostPeer: HWND? = null
    private var lastForeground: HWND? = null
    private var nextTopmostRefresh = 0L
    val supportsClickThrough: Boolean get() = user32 != null
    val supportsStableTranslucentCanvas: Boolean get() = user32 != null
    private val state = IntArray(4)
    private fun existingHandle(window: Window, api: User32): HWND? {
        val pointer = Native.getWindowPointer(window) ?: return null
        if (Pointer.nativeValue(pointer) == 0L) return null
        val hwnd = HWND(pointer)
        return hwnd.takeIf { api.IsWindow(it) }
    }

    fun reinforceTopmost(window: Window, refreshIntervalNs: Long): Boolean {
        val api = user32 ?: return true
        if (!window.isDisplayable || !window.isVisible) return false
        val hwnd = existingHandle(window, api) ?: run {
            lastTopmostPeer = null
            return false
        }
        val now = System.nanoTime()
        val foreground = api.GetForegroundWindow()
        val refresh = hwnd != lastTopmostPeer || foreground != lastForeground || now >= nextTopmostRefresh
        NativeOverlay.topmostState(Pointer.nativeValue(hwnd.pointer), refresh, state)
        val after = state[1]
        val exists = after != 0
        val isTopmost = after and NativeOverlay.TOPMOST != 0
        val isVisible = after and NativeOverlay.VISIBLE != 0
        val isMinimized = after and NativeOverlay.MINIMIZED != 0
        // A healthy peer needs no SetWindowPos call between refreshes.
        val requested = state[2] != 0 || (!refresh && state[0] == after && state[3] == 0)
        val errorCode = state[3]
        if (!exists) {
            lastTopmostPeer = null
            return false
        }
        if (!requested || !isTopmost || !isVisible || isMinimized) {
            nextTopmostRefresh = 0L
            val detail = when {
                errorCode == ERROR_INVALID_WINDOW_HANDLE -> "目标窗口仍有效；置顶请求句柄无效"
                !requested -> "系统拒绝置顶请求"
                else -> "请求成功但原生状态校验未通过"
            }
            error("无法维持词岛置顶：$errorCode（$detail）")
        }
        lastTopmostPeer = hwnd
        lastForeground = foreground
        if (state[2] != 0) nextTopmostRefresh = now + refreshIntervalNs
        return true
    }

    /** Force a fresh native topmost transition without touching persistent settings. */
    fun forceTopmost(window: Window) {
        val api = user32 ?: return
        if (!window.isDisplayable || !window.isVisible) return
        val hwnd = existingHandle(window, api) ?: return
        val flags = 0x0001 or 0x0002 or 0x0010 or 0x0200 // NOSIZE | NOMOVE | NOACTIVATE | NOOWNERZORDER
        fun place(target: HWND) {
            Native.setLastError(0)
            if (!api.SetWindowPos(hwnd, target, 0, 0, 0, 0, flags)) {
                error("无法重建词岛置顶状态：${Native.getLastError()}")
            }
        }
        // Some AWT peers ignore a repeated HWND_TOPMOST request. Leave the topmost band
        // first so the following request performs a real WS_EX_TOPMOST transition.
        place(HWND_NOTOPMOST)
        place(HWND_TOPMOST)
        if (!api.IsWindow(hwnd) || !api.IsWindowVisible(hwnd) || api.GetWindowLong(hwnd, -20) and 8 == 0) {
            error("词岛置顶状态未生效")
        }
    }

    fun clickThrough(window: Window, enabled: Boolean) {
        if (user32 == null || !window.isDisplayable) return
        val error = NativeOverlay.clickThrough(Native.getWindowID(window), enabled)
        check(error == 0) { "无法更新词岛鼠标穿透：$error" }
    }

    fun foregroundIsFullscreen(window: Window): Boolean =
        user32 != null && window.isDisplayable && NativeOverlay.fullscreen(Native.getWindowID(window))
}
