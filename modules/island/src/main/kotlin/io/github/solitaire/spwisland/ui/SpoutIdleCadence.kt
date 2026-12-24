// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui

import io.github.solitaire.spwisland.core.*

/** An already-due frame blocked by the desktop rate cap must wait for that cap. */
internal fun nextSpoutInterval(started: Long, nextFrame: Long, quiet: Boolean): Long? {
    val remaining = nextFrame - started
    if (remaining <= 0L) return null
    return if (quiet) minOf(remaining, 80_000_000L) else remaining
}

/** After all transitions have settled, a static texture needs only an occasional refresh.
 * Never freeze time-based materials, a clock, or the loading indicator. */
internal class SpoutIdleCadence {
    private var options: IslandSettings? = null
    private var previous: PlaybackSnapshot? = null
    private var since = 0L

    fun reset() {
        options = null
        previous = null
    }

    fun settled(settings: IslandSettings, snapshot: PlaybackSnapshot, now: Long): Boolean {
        if (snapshot.playing || snapshot.status == PlaybackStatus.BUFFERING ||
            settings.animateArtworkFlow ||
            (settings.backgroundStyle == IslandBackgroundStyle.CLASSIC &&
                settings.backgroundMaterial == BackgroundMaterial.FLOWING_LIGHT) ||
            settings.trailingContent == TrailingContent.CLOCK ||
            (settings.showsSpectrum && settings.spectrumColorMode == SpectrumColorMode.COVER_FLOW)) {
            reset()
            return false
        }
        if (snapshot != previous || settings != options) {
            options = settings
            previous = snapshot
            since = now
        }
        return now - since >= 1_500_000_000L
    }
}
