package io.github.solitaire.spwlyrics.codec

import io.github.solitaire.spwlyrics.domain.TimingPcm
import kotlin.math.*
import kotlin.test.*

class TimingSpectrumParityTest {
    @Test fun windowedSpectrumMatchesDirectTransformIncludingZeroPadding() {
        val n = TimingSpectrumAnalysis.FFT_SIZE
        val signal = FloatArray(n + 13) { i ->
            (.035 * cos(2 * PI * 17 * i / n) + .02 * sin(2 * PI * 311 * i / n) +
                if (i == 35) .41 else 0.0).toFloat()
        }
        val spectrum = TimingSpectrumAnalysis.analyze(TimingPcm(320, 16_000, signal))
        val window = DoubleArray(n) { .5 - .5 * cos(2 * PI * it / (n - 1)) }
        val scale = 2 / window.sum()
        val hop = 128
        assertEquals(9, spectrum.columns)
        for (column in listOf(0, 4, 8)) {
            val center = column * hop
            val samples = DoubleArray(n) { signal.getOrElse(center + it - n / 2) { 0f } * window[it] }
            var bin = 1
            for (band in 0 until spectrum.bands) {
                val end = (64 * expm1(ln1p(n / 128.0) * (band + 1) / spectrum.bands)).roundToInt()
                var peak = 0.0
                while (bin <= end) {
                    var re = 0.0
                    var im = 0.0
                    for (i in samples.indices) {
                        val angle = -2 * PI * bin * i / n
                        re += samples[i] * cos(angle)
                        im += samples[i] * sin(angle)
                    }
                    peak = maxOf(peak, hypot(re, im) * scale)
                    bin++
                }
                val db = 20 * log10(maxOf(peak, 1e-6))
                val level = (((db + 90) / 75).coerceIn(0.0, 1.0) * 255).roundToInt().toByte()
                assertEquals(level, spectrum.levels[(spectrum.bands - 1 - band) * spectrum.columns + column],
                    "column $column, band $band")
            }
            assertEquals(n / 2 + 1, bin)
            assertEquals((center until minOf(signal.size, center + hop)).maxOf { abs(signal[it]) }, spectrum.peaks[column])
        }
    }

    @Test fun cancellationDoesNotContaminateTheNextAnalysis() {
        val input = TimingPcm(0, 16_000, FloatArray(513) { .03f })
        val expected = TimingSpectrumAnalysis.analyze(input)
        var calls = 0
        assertFailsWith<InterruptedException> { TimingSpectrumAnalysis.analyze(input) { ++calls == 2 } }
        assertContentEquals(expected.levels, TimingSpectrumAnalysis.analyze(input).levels)
    }
}
