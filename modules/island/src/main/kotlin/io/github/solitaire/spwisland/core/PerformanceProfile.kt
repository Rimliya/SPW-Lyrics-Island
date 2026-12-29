// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.core

enum class SpectrumMode { LIVE, SYNTHETIC }

/** Central performance budget for rendering, background work and optional host integration. */
enum class PerformanceProfile(
    val maxFrameRate: Int,
    val animateLayout: Boolean,
    val detailedKaraoke: Boolean,
    val renderBackgroundProgress: Boolean,
    val hiddenPointerIntervalNs: Long,
    val lyricLookAhead: Int,
    val spectrumMode: SpectrumMode,
    val screenCheckIntervalNs: Long,
    val topmostCheckIntervalNs: Long,
    val topmostRefreshIntervalNs: Long,
    val topmostRetryIntervalNs: Long,
    val visibilityCheckIntervalMs: Long,
    val metadataRecoveryIntervalMs: Long,
    val externalPlaybackIntervalMs: Long,
    val diagnosticSampleIntervalNs: Long,
    val diagnosticStallTimeoutNs: Long
) {
    STANDARD(120, true, true, true, 25_000_000L, 3, SpectrumMode.LIVE,
        screenCheckIntervalNs = 400_000_000L,
        topmostCheckIntervalNs = 100_000_000L,
        topmostRefreshIntervalNs = 1_000_000_000L,
        topmostRetryIntervalNs = 1_000_000_000L,
        visibilityCheckIntervalMs = 1_000L,
        metadataRecoveryIntervalMs = 2_000L,
        externalPlaybackIntervalMs = 500L,
        diagnosticSampleIntervalNs = 1_000_000_000L,
        diagnosticStallTimeoutNs = 5_000_000_000L),
    LOW(15, false, false, false, 66_666_667L, 1, SpectrumMode.SYNTHETIC,
        screenCheckIntervalNs = 1_500_000_000L,
        topmostCheckIntervalNs = 500_000_000L,
        topmostRefreshIntervalNs = 5_000_000_000L,
        topmostRetryIntervalNs = 5_000_000_000L,
        visibilityCheckIntervalMs = 5_000L,
        metadataRecoveryIntervalMs = 10_000L,
        externalPlaybackIntervalMs = 1_000L,
        diagnosticSampleIntervalNs = 5_000_000_000L,
        diagnosticStallTimeoutNs = 15_000_000_000L);

    val preciseFrameTiming get() = this == STANDARD
    val animateArtworkFlow get() = this == STANDARD
    val renderDesktopBackdrop get() = this == STANDARD
    val playbackQueueIntervalMs get() = if (this == STANDARD) 1_000L else 5_000L
    // Retain the combined overlay ceiling for glass, blur and ordinary backgrounds.
    val maxBackdropFrameRate get() = maxFrameRate
}

val IslandSettings.performance: PerformanceProfile
    get() = if (lowPerformance) PerformanceProfile.LOW else PerformanceProfile.STANDARD

/** Only materials that actually sample the desktop should request a native surface. */
internal val IslandSettings.desktopBackdrop: IslandBackgroundStyle?
    get() = when (backgroundStyle) {
        IslandBackgroundStyle.GAUSSIAN_BLUR, IslandBackgroundStyle.LIQUID_GLASS ->
            backgroundStyle.takeIf { performance.renderDesktopBackdrop }
        else -> null
    }

internal val IslandSettings.animateArtworkFlow: Boolean
    get() = backgroundStyle == IslandBackgroundStyle.ARTWORK_FLOW && performance.animateArtworkFlow

/** Desktop-only. The OBS sender uses a fixed canvas and never requests an extra audio channel. */
internal val IslandSettings.vibrateOnBass: Boolean
    get() = enabled && bassVibration && performance.spectrumMode == SpectrumMode.LIVE
