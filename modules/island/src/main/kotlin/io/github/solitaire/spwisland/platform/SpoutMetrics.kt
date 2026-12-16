// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.platform

import java.util.Locale

/** One configuration and renderer only. Frames keep their original session across an asynchronous send. */
internal class SpoutMetrics(private val session: Long, private var start: Long) {
    private val prepare = LongArray(1024)
    private val queue = LongArray(1024)
    private val paint = LongArray(1024)
    private val upload = LongArray(1024)
    private val total = LongArray(1024)
    private var attempts = 0L
    private var sends = 0L
    private var drops = 0L
    private var errors = 0L
    private var sentTotal = 0L
    private var droppedTotal = 0L
    private var paintMax = 0L
    private var uploadMax = 0L

    @Synchronized fun attempt() { attempts++ }
    @Synchronized fun drop() { drops++; droppedTotal++ }
    @Synchronized fun error() {
        errors++
        // A failed sender may be reset before this window can be published.
        println("[SPW Spout] failedFrame session=$session errors=$errors attempts=$attempts sent=$sends windowDropped=$drops")
    }

    @Synchronized
    fun sent(begin: Long, queued: Long, paintStart: Long, uploadStart: Long, end: Long) {
        val i = (sends % total.size).toInt()
        prepare[i] = queued - begin
        queue[i] = paintStart - queued
        paint[i] = uploadStart - paintStart
        upload[i] = end - uploadStart
        total[i] = end - begin
        paintMax = maxOf(paintMax, paint[i])
        uploadMax = maxOf(uploadMax, upload[i])
        sends++
        sentTotal++
    }

    internal data class Window(
        val session: Long, val durationNs: Long, val attempts: Long, val sends: Long, val drops: Long,
        val errors: Long, val frames: Long, val dropped: Long, val paintMax: Long, val uploadMax: Long,
        val prepare95: Long, val queue95: Long, val paint95: Long, val upload95: Long, val total95: Long,
    ) {
        val fps get() = sends * 1e9 / durationNs

        fun format(mode: String, target: Int): String = String.format(Locale.ROOT,
            "[SPW Spout] fps=%.1f frames=%d dropped=%d mode=%s paintMaxMs=%.2f uploadMaxMs=%.2f renderP95Ms=%.2f " +
                "session=%d target=%d windowMs=%.2f attempts=%d sent=%d windowDropped=%d errors=%d " +
                "prepareP95Ms=%.2f queueP95Ms=%.2f paintP95Ms=%.2f uploadP95Ms=%.2f",
            fps, frames, dropped, mode, paintMax / 1e6, uploadMax / 1e6, total95 / 1e6, session, target,
            durationNs / 1e6, attempts, sends, drops, errors, prepare95 / 1e6, queue95 / 1e6, paint95 / 1e6, upload95 / 1e6,
        )
    }

    @Synchronized
    fun poll(now: Long): Window? {
        val duration = now - start
        if (duration < 10_000_000_000L) return null
        val count = minOf(sends, total.size.toLong()).toInt()
        fun p95(values: LongArray): Long {
            if (count == 0) return 0
            val sample = values.copyOf(count)
            sample.sort()
            return sample[(count * 95 - 1) / 100]
        }
        val result = Window(session, duration, attempts, sends, drops, errors, sentTotal, droppedTotal,
            paintMax, uploadMax, p95(prepare), p95(queue), p95(paint), p95(upload), p95(total))
        start = now
        attempts = 0
        sends = 0
        drops = 0
        errors = 0
        paintMax = 0
        uploadMax = 0
        return result
    }
}
