// SPDX-License-Identifier: GPL-3.0-only
package io.github.solitaire.spwisland.ui

/** Keep desktop rendering within its cap when Spout or a gesture requests an earlier wakeup. */
internal class IslandFrameClock {
    private var deadline = 0L
    private var pacedInterval = 0L
    private var cadenceStart: Long? = null

    var started = 0L
        private set

    fun frameStarted(now: Long) { started = now }

    fun scheduled(now: Long, interval: Long, precise: Boolean, delay: Long) {
        deadline = now + delay
        pacedInterval = if (precise) interval else 0L
    }

    /**
     * Rejects scheduler wakeups that arrive ahead of the requested desktop cadence.
     * The cadence anchor advances only for deliveries that actually render a frame, so
     * timer rounding or a shorter Spout deadline cannot make the overlay exceed its cap.
     */
    fun earlyDeliveryDelay(now: Long, interval: Long): Long? {
        val previous = cadenceStart
        if (previous != null) {
            // A late precise tick may return to phase, but never run ahead of its deadline.
            val earliest = if (pacedInterval == interval) deadline else previous + interval
            if (now < earliest) return earliest - now
        }
        cadenceStart = now
        return null
    }
}
