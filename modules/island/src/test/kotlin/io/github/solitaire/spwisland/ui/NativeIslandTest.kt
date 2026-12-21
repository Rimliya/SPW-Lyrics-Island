// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui

import io.github.solitaire.spwisland.core.PlaybackRateRegression
import io.github.solitaire.spwisland.host.checkConfigWatch
import io.github.solitaire.spwisland.host.checkQueueSelection
import io.github.solitaire.spwisland.ui.gpu.*
import org.junit.jupiter.api.Test
import javax.swing.SwingUtilities

class NativeIslandTest {
    @Test fun playbackRate() = PlaybackRateRegression.main(emptyArray())
    @Test fun nativeMotion() = checkNativeMotion()
    @Test fun nativePacing() = checkFramePacing()
    @Test fun classicLight() = checkClassicLight()
    @Test fun fontPreview() = checkFontPreview()
    @Test fun artworkFlow() = checkArtworkFlow()
    @Test fun spoutArtworkFlow() = checkSpoutArtworkFlow()
    @Test fun gaussianBlur() = checkGaussianBlur()
    @Test fun queueSelection() = checkQueueSelection()
    @Test fun queuePlacement() = checkQueuePlacement()
    @Test fun queueInteraction() = SwingUtilities.invokeAndWait { checkQueueInteraction() }
    @Test fun configWatch() = checkConfigWatch()
}

/** Opt-in hardware checks. Run on an unlocked Windows desktop. */
object NativeDesktopChecks {
    @JvmStatic fun main(args: Array<String>) {
        when (args.single()) {
            "glyphs" -> checkNativeMotionGpu()
            "flow" -> checkArtworkFlow(gpu = true)
            "blur" -> checkWindowsBlur()
            "picker" -> checkNativeFontPicker()
            "overlay" -> io.github.solitaire.spwisland.platform.checkWindowsOverlay()
            else -> error("Select glyphs, flow, blur, picker or overlay")
        }
    }
}
