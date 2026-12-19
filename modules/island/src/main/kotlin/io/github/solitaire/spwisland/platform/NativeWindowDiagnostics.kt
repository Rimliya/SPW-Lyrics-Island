// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.platform

import com.sun.jna.Native
import com.sun.jna.Platform
import java.awt.Window

/** OS state describes the native window, not the compositor's final pixels. */
internal object NativeWindowDiagnostics {
    fun read(window: Window): Map<String, Any?> {
        if (!Platform.isWindows() || !window.isDisplayable)
            return mapOf("nativeVisibility" to "unknown", "compositorVisibility" to "unknown")
        val names = arrayOfNulls<String>(64)
        val data = NativeOverlay.snapshot(Native.getWindowID(window), names)
        val exists = data[1] != 0
        fun flag(mask: Int) = data[1] and mask != 0
        return mapOf("nativeExists" to exists, "nativeVisible" to flag(NativeOverlay.VISIBLE),
            "minimized" to if (exists) flag(NativeOverlay.MINIMIZED) else "unknown",
            "showCommand" to data[0].takeIf { it >= 0 },
            "nativeTopmost" to flag(NativeOverlay.TOPMOST),
            "nativeStyle" to mapOf("layered" to flag(NativeOverlay.LAYERED),
                "clickThrough" to flag(NativeOverlay.TRANSPARENT)),
            "nativeBounds" to if (flag(NativeOverlay.HAS_BOUNDS)) data.slice(2..5) else null,
            "overlappingTopmostAbove" to names.filterNotNull(),
            "compositorVisibility" to "unknown")
    }
}
