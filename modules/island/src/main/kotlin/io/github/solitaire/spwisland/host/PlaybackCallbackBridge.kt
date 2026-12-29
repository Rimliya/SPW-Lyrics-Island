// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.host

import io.github.solitaire.spwisland.core.LyricLine
import io.github.solitaire.spwisland.core.PlaybackStatus
import io.github.solitaire.spwisland.core.Track
import com.xuncorp.spw.workshop.api.PlaybackExtensionPoint

/** Preserves host callbacks delivered before the plugin runtime is ready. */
internal class PlaybackCallbackBridge {
    private var runtime: IslandRuntime? = null
    private var track: Track? = null
    private var mediaItem: PlaybackExtensionPoint.MediaItem? = null
    private var status: PlaybackStatus? = null
    private var playing: Boolean? = null
    private var position: Long? = null
    private var line: LyricLine? = null
    private var lyrics: List<LyricLine>? = null

    // SPW can replay the same document through a newly constructed extension instance.
    // All instances use this one bridge. Reference identity fences off stale asynchronous loads.
    class LyricSource(val track: Track? = null, val hints: LyricsTimingHints? = null)

    @Volatile var lyricSource = LyricSource()
        private set

    fun loadWithTimingHints(track: Track, load: () -> String?): String? {
        val ticket = synchronized(this) {
            val active = lyricSource.track
            if (active != null && (active.path != track.path || active.playbackId != track.playbackId)) return null
            LyricSource(track).also { lyricSource = it }
        }
        // Disk access and XML parsing must not block position or seek callbacks.
        val text = load()
        if (lyricSource !== ticket) return null
        val hints = LyricsTimingHints.parse(text)
        return synchronized(this) {
            if (lyricSource !== ticket) return null
            if (hints != null) lyricSource = LyricSource(track, hints)
            text
        }
    }

    @Synchronized fun attach(target: IslandRuntime) {
        track?.let { target.trackChanged(it, mediaItem) }
        status?.let(target::stateChanged)
        position?.let(target::positionChanged)
        playing?.let(target::playingChanged)
        lyrics?.let(target::lyricsChanged)
        line?.let(target::lineChanged)
        clearPending()
        runtime = target
    }

    @Synchronized fun detach(target: IslandRuntime) {
        if (runtime != null && runtime !== target) return
        runtime = null
        lyricSource = LyricSource()
        clearPending()
    }

    @Synchronized fun trackChanged(value: Track, item: PlaybackExtensionPoint.MediaItem? = null) {
        lyricSource = LyricSource(value)
        runtime?.let { it.trackChanged(value, item); return }
        track = value
        mediaItem = item
        line = null
        lyrics = null
        position = null
    }

    @Synchronized fun stateChanged(value: PlaybackStatus) {
        if (value == PlaybackStatus.IDLE || value == PlaybackStatus.ENDED) lyricSource = LyricSource()
        runtime?.let { it.stateChanged(value); return }
        status = value
        if (value == PlaybackStatus.IDLE || value == PlaybackStatus.ENDED) {
            playing = false
            line = null
            lyrics = null
            if (value == PlaybackStatus.IDLE) {
                track = null
                mediaItem = null
                position = 0
            }
        }
    }

    @Synchronized fun playingChanged(value: Boolean) {
        runtime?.let { it.playingChanged(value); return }
        playing = value
    }

    @Synchronized fun positionChanged(value: Long) {
        runtime?.let { it.positionChanged(value); return }
        position = value
    }

    @Synchronized fun seek(value: Long) {
        runtime?.let { it.seekChanged(value); return }
        position = value
        line = null
    }

    @Synchronized fun lineChanged(value: LyricLine?, source: LyricSource) {
        if (source !== lyricSource) return
        runtime?.let { it.lineChanged(value); return }
        if (value != null) line = value
    }

    @Synchronized fun lyricsChanged(value: List<LyricLine>, source: LyricSource) {
        if (source !== lyricSource) return
        runtime?.let { it.lyricsChanged(value); return }
        lyrics = value
        if (line !in value) line = null
    }

    private fun clearPending() {
        track = null
        mediaItem = null
        status = null
        playing = null
        position = null
        line = null
        lyrics = null
    }
}
