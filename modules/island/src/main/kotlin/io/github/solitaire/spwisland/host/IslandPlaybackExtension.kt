// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.host

import com.xuncorp.spw.workshop.api.PlaybackExtensionPoint
import io.github.solitaire.spwisland.core.*
import io.github.solitaire.spwisland.diagnostics.IslandLog

/** Registered through META-INF/extensions.idx; never supplies or replaces the host's lyrics. */
class IslandPlaybackExtension : PlaybackExtensionPoint {
    @Volatile private var hints = Pending()
    private class Pending {
        @Volatile var value: LyricsTimingHints? = null
    }

    /** Keep parsing outside locks. A newer load or stop invalidates an older callback. */
    internal fun loadWithTimingHints(load: () -> String?): String? {
        val ticket = Pending()
        hints = ticket
        val document = load()
        if (hints === ticket) ticket.value = LyricsTimingHints.parse(document)
        return document
    }

    override fun onBeforeLoadLyrics(mediaItem: PlaybackExtensionPoint.MediaItem): String? {
        callback("load_lyrics") { IslandPlugin.playback.trackChanged(mediaItem.toTrack(), mediaItem) }
        return null
    }
    override fun onStateChanged(state: PlaybackExtensionPoint.State) {
        if (state == PlaybackExtensionPoint.State.Idle || state == PlaybackExtensionPoint.State.Ended) hints = Pending()
        IslandLog.state("playback", "state", state.toString())
        callback("state") { IslandPlugin.playback.stateChanged(when (state) {
            PlaybackExtensionPoint.State.Idle -> PlaybackStatus.IDLE
            PlaybackExtensionPoint.State.Buffering -> PlaybackStatus.BUFFERING
            PlaybackExtensionPoint.State.Ready -> PlaybackStatus.READY
            PlaybackExtensionPoint.State.Ended -> PlaybackStatus.ENDED
        }) }
    }
    override fun onIsPlayingChanged(isPlaying: Boolean) {
        IslandLog.state("playback", "playing", isPlaying.toString())
        callback("playing") { IslandPlugin.playback.playingChanged(isPlaying) }
    }
    override fun onPositionUpdated(position: Long) { callback("position") { IslandPlugin.playback.positionChanged(position) } }
    override fun onSeekTo(position: Long) {
        IslandLog.event("playback", "seek.callback", mapOf("positionMs" to position))
        callback("seek") { IslandPlugin.playback.seek(position) }
    }
    override fun onLyricsLineUpdated(lyricsLine: PlaybackExtensionPoint.LyricsLine?) {
        callback("lyric_line") {
            // A line callback and its document must use the same (start, end, text) identity.
            val current = hints
            val line = lyricsLine?.toLyricLine(current.value)
            if (hints === current) IslandPlugin.playback.lineChanged(line)
        }
    }
    override fun onLyricsLinesUpdated(lyricsLines: List<PlaybackExtensionPoint.LyricsLine>) {
        callback("lyric_document") {
            val current = hints
            val snapshot = current.value
            val rows = lyricsLines.map { it.toLyricLine(snapshot) }
            if (hints === current) IslandPlugin.playback.lyricsChanged(rows)
        }
    }
    private inline fun callback(name: String, action: () -> Unit) {
        try { action() } catch (error: Throwable) {
            IslandLog.failure("playback", "$name.callback_failed", error); throw error
        }
    }
}

private fun PlaybackExtensionPoint.LyricsLine.toLyricLine(hints: LyricsTimingHints?): LyricLine {
    val line = LyricLine(startTime, maxOf(startTime, endTime), pureMainText, pureSubText,
        lyricsCells.map { Word(it.startTime, it.endTime, it.text) },
        hasExplicitEnd = endTime > startTime)
    return hints?.refine(line) ?: line
}
