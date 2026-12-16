package io.github.solitaire.spwisland.platform

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SpoutMetricsTest {
    @Test fun actualFramesAndEndToEndLatenciesBelongToTheirOwnWindow() {
        val prior = SpoutMetrics(4, 0)
        val next = SpoutMetrics(5, 90_000_000_000)
        repeat(601) { prior.attempt() }
        prior.sent(0, 50, 100, 150, 200)
        repeat(303) { next.attempt() }
        next.drop()
        next.drop()
        next.error()
        repeat(300) { next.sent(100, 110, 130, 170, 200) }
        assertNull(next.poll(99_999_999_999))
        val report = assertNotNull(next.poll(100_000_000_000))
        assertEquals(5, report.session)
        assertEquals(30.0, report.fps)
        assertEquals(303, report.attempts)
        assertEquals(300, report.frames)
        assertEquals(2, report.drops)
        assertEquals(1, report.errors)
        assertEquals(10, report.prepare95)
        assertEquals(20, report.queue95)
        assertEquals(40, report.paint95)
        assertEquals(30, report.upload95)
        assertEquals(100, report.total95)
        val idle = assertNotNull(next.poll(110_000_000_000))
        assertEquals(0.0, idle.fps)
        assertEquals(0, idle.paintMax)
        assertEquals(0, idle.uploadMax)
        assertEquals(300, idle.frames)
        assertEquals(0, idle.drops)
    }

    @Test fun nearestRankPercentileExcludesSingleColdFrame() {
        val metrics = SpoutMetrics(1, 0)
        repeat(20) { metrics.sent(0, 1, 2, 3, if (it == 0) 500 else 4) }
        val result = assertNotNull(metrics.poll(10_000_000_000))
        assertEquals(4, result.total95)
        assertEquals(497, result.uploadMax)
    }
}
