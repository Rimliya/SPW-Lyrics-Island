package io.github.solitaire.spwlyrics.application

import io.github.solitaire.spwlyrics.domain.TrackQuery
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Replays a missed startup load through the host, preserving its local-lyrics and replacement flow. */
internal class LyricsStartupRecovery(
    private val worker: ScheduledExecutorService,
    private val currentTrack: () -> TrackQuery?,
    private val bridge: LyricsRefreshBridge,
    private val callbacksReady: () -> Boolean,
) : AutoCloseable {
    private var pending: ScheduledFuture<*>? = null
    private class Attempt(val query: TrackQuery, var completed: Boolean = false)
    @Volatile private var observed: Attempt? = null
    private var attempts = 0
    @Volatile private var closed = false

    /** Start only after the runtime is published and able to receive the replayed callback. */
    @Synchronized
    fun start() {
        if (closed || pending != null) return
        pending = worker.scheduleWithFixedDelay(::recover, RETRY_DELAY_MILLIS, RETRY_DELAY_MILLIS, TimeUnit.MILLISECONDS)
    }

    /** A slow local read already proves that the host delivered its callback. */
    fun <T> beforeLoad(query: TrackQuery, load: () -> T): T {
        val attempt = synchronized(this) {
            if (closed) null else Attempt(query).also { observed = it }
        } ?: return load()
        var completed = false
        try {
            return load().also { completed = true }
        } finally {
            synchronized(this) {
                if (observed === attempt) {
                    if (completed) attempt.completed = true else observed = null
                }
            }
        }
    }

    internal fun recover() {
        if (closed) return
        val current = runCatching(currentTrack).getOrNull()
        val previous = synchronized(this) {
            if (closed) return
            val active = observed
            if (current != null && active != null && active.query.path == current.path &&
                active.query.trackId == current.trackId) {
                if (active.completed) close()
                return
            }
            attempts++
            active
        }
        val ready = runCatching(callbacksReady).getOrDefault(false)
        // A callback may have arrived during host discovery. Never call the host under the lock.
        if (closed || observed !== previous) return
        val reloaded = current != null && runCatching(bridge::reloadCurrentLyrics).getOrDefault(false)
        // Another extension may supply lyrics before ours is called. Once our extension is available,
        // a verified host load is enough; replaying until our own callback arrives would loop.
        if ((ready && reloaded) || attempts >= MAX_ATTEMPTS) close()
    }

    @Synchronized
    override fun close() {
        closed = true
        pending?.cancel(false)
        pending = null
        observed = null
    }

    private companion object {
        const val RETRY_DELAY_MILLIS = 500L
        const val MAX_ATTEMPTS = 60
    }
}
