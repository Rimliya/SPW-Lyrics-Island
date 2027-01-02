package io.github.solitaire.spwlyrics.codec

import io.github.solitaire.spwlyrics.domain.TimingPcm
import io.github.solitaire.spwlyrics.domain.TimingSpectrum
import kotlin.math.*

/** Windowed STFT, independent of decoding, the host and Compose. */
internal object TimingSpectrumAnalysis {
    const val FFT_SIZE = 1024
    const val BANDS = 128
    // Fuse bit reversal into the window pass. Only immutable tables are shared across analyses.
    private val reversed = IntArray(FFT_SIZE) { Integer.reverse(it) ushr (32 - FFT_SIZE.countTrailingZeroBits()) }
    private val window = DoubleArray(FFT_SIZE) { .5 - .5 * cos(2 * PI * it / (FFT_SIZE - 1)) }
    private val powerScale = (2 / window.sum()).let { it * it }
    private val cosines = DoubleArray(FFT_SIZE / 2) { cos(-2 * PI * it / FFT_SIZE) }
    private val sines = DoubleArray(FFT_SIZE / 2) { sin(-2 * PI * it / FFT_SIZE) }

    // Logarithmic above the low-frequency knee. Every positive bin occurs exactly once, up to Nyquist.
    private val bandEnd = IntArray(BANDS) { band ->
        val knee = 64.0
        (knee * expm1(ln1p(FFT_SIZE / (2 * knee)) * (band + 1) / BANDS)).roundToInt()
    }

    fun analyze(pcm: TimingPcm, cancelled: () -> Boolean = { false }): TimingSpectrum {
        require(pcm.sampleRate > 0 && pcm.samples.isNotEmpty()) { "此时间段没有可分析的音频。" }
        val hop = maxOf(128, ceil(pcm.samples.size / 2000.0).toInt())
        val columns = (pcm.samples.size + hop - 1) / hop
        val levels = ByteArray(columns * BANDS)
        val peaks = FloatArray(columns)
        val real = DoubleArray(FFT_SIZE)
        val imaginary = DoubleArray(FFT_SIZE)
        repeat(columns) { column ->
            if (cancelled() || Thread.currentThread().isInterrupted) throw InterruptedException()
            val center = column * hop
            repeat(FFT_SIZE) { i -> real[reversed[i]] = pcm.samples.getOrElse(center + i - FFT_SIZE / 2) { 0f } * window[i] }
            imaginary.fill(0.0)
            transformReversed(real, imaginary)
            var bin = 1
            repeat(BANDS) { band ->
                var peak = 0.0
                while (bin <= bandEnd[band]) {
                    peak = maxOf(peak, real[bin] * real[bin] + imaginary[bin] * imaginary[bin])
                    bin++
                }
                val decibels = 10 * log10(maxOf(peak * powerScale, 1e-12))
                levels[(BANDS - 1 - band) * columns + column] = (((decibels + 90) / 75).coerceIn(0.0, 1.0) * 255).roundToInt().toByte()
            }
            for (i in center until minOf(center + hop, pcm.samples.size)) peaks[column] = maxOf(peaks[column], abs(pcm.samples[i]))
        }
        return TimingSpectrum(pcm.startMs, (pcm.samples.size * 1000L / pcm.sampleRate).coerceAtLeast(1), columns, BANDS, levels, peaks)
    }

    private fun transformReversed(real: DoubleArray, imaginary: DoubleArray) {
        var length = 2
        while (length <= FFT_SIZE) {
            val phaseStep = FFT_SIZE / length
            for (offset in 0 until FFT_SIZE step length) {
                for (k in 0 until length / 2) {
                    val a = offset + k; val b = a + length / 2
                    val phase = k * phaseStep
                    val cosine = cosines[phase]
                    val sine = sines[phase]
                    val r = real[b] * cosine - imaginary[b] * sine
                    val im = real[b] * sine + imaginary[b] * cosine
                    real[b] = real[a] - r; imaginary[b] = imaginary[a] - im
                    real[a] += r; imaginary[a] += im
                }
            }
            length *= 2
        }
    }
}
