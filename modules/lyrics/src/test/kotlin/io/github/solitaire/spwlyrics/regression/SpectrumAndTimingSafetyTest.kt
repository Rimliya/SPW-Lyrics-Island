package io.github.solitaire.spwlyrics.regression

import io.github.solitaire.spwlyrics.application.TimingAudioDecoder
import io.github.solitaire.spwlyrics.codec.TimingSpectrumAnalysis
import io.github.solitaire.spwlyrics.codec.TimingWordPreparation
import io.github.solitaire.spwlyrics.codec.TtmlEditCodec
import io.github.solitaire.spwlyrics.domain.TimingPcm
import io.github.solitaire.spwlyrics.domain.TimingSplit
import io.github.solitaire.spwlyrics.integration.TimingLowPass
import io.github.solitaire.spwlyrics.integration.timingui.TimingSpectrumController
import java.awt.EventQueue
import java.nio.file.Path
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class SpectrumAndTimingSafetyTest {
    @Test fun filterPreservesPassbandAndRejectsAliasesAtBothCommonRates() {
        for (rate in listOf(44_100, 48_000, 96_000)) {
            val filter = TimingLowPass(rate, 16_000)
            fun level(hz: Double): Double {
                val samples = FloatArray(rate + 2 * filter.radius) { sin(2 * PI * hz * it / rate).toFloat() }
                return sqrt((0 until 16_000).sumOf { i ->
                    val position = i.toLong() * rate
                    val value = filter.sample(samples, filter.radius + (position / 16_000).toInt(), (position % 16_000).toInt())
                    value.toDouble() * value
                } / 16_000)
            }
            assertTrue(level(4_000.0) in 0.69..0.72)
            assertTrue(level(12_000.0) < .001)
            assertTrue(level(12_062.5) < .001)
        }
    }

    @Test fun consecutiveNarrowTonesDoNotFallBetweenDisplayBands() {
        for (bin in listOf(2, 47, 128, 250, 252, 256, 257, 389, 490)) {
            val input = FloatArray(4096) { (.1 * sin(2 * PI * bin * it / 1024)).toFloat() }
            val spectrum = TimingSpectrumAnalysis.analyze(TimingPcm(0, 16_000, input))
            val brightest = (0 until spectrum.bands).maxOf { row ->
                spectrum.levels[row * spectrum.columns + spectrum.columns / 2].toInt() and 255
            }
            assertTrue(brightest > 210, "missing FFT bin $bin")
        }
    }

    @Test fun zoomedWindowsRemainCoveredWhileFollowingPlayback() {
        val requests = LinkedBlockingQueue<LongRange>()
        val decoder = object : TimingAudioDecoder {
            override fun decode(path: Path, startMs: Long, durationMs: Long, cancelled: () -> Boolean): TimingPcm {
                requests.add(startMs until startMs + durationMs)
                return TimingPcm(startMs, 100, FloatArray((durationMs / 10).toInt()))
            }
            override fun cancel() {}
        }
        val controller = TimingSpectrumController(decoder)
        val file = Path.of("window.flac")
        try {
            for (span in listOf(16_000L, 32_000L, 60_000L)) {
                EventQueue.invokeAndWait {
                    if (span == 16_000L) controller.follow(file, 120_000, 240_000)
                    else controller.zoom(false, 120_000)
                }
                val range = assertNotNull(requests.poll(4, TimeUnit.SECONDS))
                assertTrue(120_000 - span / 2 in range && 120_000 + span / 2 - 1 in range, "$range misses $span")
                EventQueue.invokeAndWait {
                    repeat(20) { controller.follow(file, 120_000L + it * 20, 240_000) }
                }
                assertEquals(null, requests.poll(150, TimeUnit.MILLISECONDS))
            }
        } finally {
            EventQueue.invokeAndWait(controller::close)
        }
    }

    @Test fun untimedTooShortAndOtherVoiceRowsKeepTheirEditableText() {
        val raw = """<tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata"><body><div>
            <p>A B</p><p begin="1s" end="1.001s">A B C</p>
            <p begin="2s" ttm:agent="a">A B</p><p begin="4s" ttm:agent="b">C D</p>
            </div></body></tt>"""
        val change = TimingWordPreparation.prepare(TtmlEditCodec.openRaw(raw), TimingSplit.WHITESPACE)
        assertEquals(raw, change.raw)
        assertTrue("4 行" in change.message)
        val timed = raw.replace("ttm:agent=\"b\"", "ttm:agent=\"a\"")
        val rows = TtmlEditCodec.openRaw(TimingWordPreparation.prepare(TtmlEditCodec.openRaw(timed), TimingSplit.WHITESPACE).raw).lines
        assertEquals(listOf(0, 0, 2, 0), rows.map { it.words.size })
        assertTrue(rows.flatMap { it.words }.all { it.start != it.end })
    }
}
