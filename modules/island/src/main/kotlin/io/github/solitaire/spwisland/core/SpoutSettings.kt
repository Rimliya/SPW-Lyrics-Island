// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.core

/** Windows output configuration; contains no native or UI dependencies. */
data class SpoutSettings(
    val enabled: Boolean = true,
    val name: String = "SPW Lyrics Island",
    val fps: Int = 30,
    val width: Int = 1280,
    val height: Int = 512,
    val adapter: Int = -1,
    /** Ordinary receivers do not signal demand. Only enable this for the companion OBS filter. */
    val sceneOnly: Boolean = false
) : java.io.Serializable
