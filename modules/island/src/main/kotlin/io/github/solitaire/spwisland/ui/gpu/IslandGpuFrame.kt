// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui.gpu

import io.github.solitaire.spwisland.core.*
import io.github.solitaire.spwisland.longtone.LongToneAnalysis
import io.github.solitaire.spwisland.ui.*
import java.awt.Rectangle

/** EDT snapshot consumed by the native painter; Swing components only retain interaction state. */
internal data class IslandGpuFrame(
    val width: Int, val height: Int, val content: IslandContentGeometry, val controlIsland: ControlIsland?,
    val settings: IslandSettings, val snapshot: PlaybackSnapshot,
    val outgoing: PlaybackSnapshot?, val lyrics: IslandLyricsLayout, val previousLyrics: IslandLyricsLayout?,
    val longTones: LongToneAnalysis, val bands: FloatArray, val transition: Double,
    val progressMode: BackgroundProgressMode, val progressOpacity: Double,
    val info: ShapedText?, val infoText: String?, val controls: List<Control>, val progress: PlaybackProgress.Presentation?,
    val progressBounds: Rectangle?, val hoverPose: IslandHoverMotion.Pose, val surfaceX: Int, val surfaceY: Int,
    val queue: QueueContent? = null, val nativeBlur: Boolean = false, val outlineInset: Double = 0.0
) {
    fun hoverGeometry(previous: IslandHoverGeometry.Frame? = null) = IslandHoverGeometry.frame(controlIsland?.main?.width ?: width,
        controlIsland?.main?.height ?: height, settings.shape, settings.cornerRoundness,
        settings.squircle, hoverPose, previous, controlIsland, outlineInset)

    data class Control(val bounds: Rectangle, val icon: PlaybackIcon, val color: Int, val pressed: Boolean)
}
