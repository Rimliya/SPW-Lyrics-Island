// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui.gpu

import org.jetbrains.skiko.FrameBuffering
import org.jetbrains.skiko.GraphicsApi
import org.jetbrains.skiko.SkiaLayerProperties
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class IslandLayerPropertiesTest {
    private val mib = 1024L * 1024
    private val original = SkiaLayerProperties(
        isVsyncEnabled = true,
        isVsyncFramelimitFallbackEnabled = true,
        frameBuffering = FrameBuffering.DOUBLE,
        renderApi = GraphicsApi.DIRECT3D,
        gpuResourceCacheLimit = 192 * mib,
    )

    @Test fun onlyCacheBudgetChangesOnTheOverlay() {
        val local = original.forIslandWindow(onWindows = true)
        assertEquals(32 * mib, local.gpuResourceCacheLimit)
        assertEquals(192 * mib, original.gpuResourceCacheLimit)
        assertEquals(original, local.copy(gpuResourceCacheLimit = original.gpuResourceCacheLimit))
        assertEquals(32 * mib, original.copy(gpuResourceCacheLimit = -1).forIslandWindow(true).gpuResourceCacheLimit)
    }

    @Test fun retainsStricterBudgetsAndOtherPlatforms() {
        for (limit in listOf(0L, 8 * mib, 32 * mib)) {
            val layer = original.copy(gpuResourceCacheLimit = limit)
            assertSame(layer, layer.forIslandWindow(onWindows = true))
        }
        assertSame(original, original.forIslandWindow(onWindows = false))
    }
}
