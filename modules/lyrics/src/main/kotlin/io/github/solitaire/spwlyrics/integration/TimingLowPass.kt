package io.github.solitaire.spwlyrics.integration

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/** Polyphase windowed sinc. Symmetric lookahead keeps the output sample on the requested timestamp. */
internal class TimingLowPass(sourceRate: Int, private val targetRate: Int) {
    private val ratio = targetRate.toDouble() / sourceRate
    val radius = ceil(12 / ratio).toInt().coerceIn(12, 512)
    private val phases = (targetRate / gcd(sourceRate, targetRate)).coerceAtMost(512)
    private val kernels = Array(phases) { phase ->
        val cutoff = ratio * .89
        val weights = FloatArray(2 * radius + 1) { i ->
            val distance = i - radius - phase.toDouble() / phases
            val x = PI * distance * cutoff
            val w = PI * distance / radius
            if (w < -PI || w > PI) 0f
            else ((if (x == 0.0) 1.0 else sin(x) / x) * (.42 + .5 * cos(w) + .08 * cos(2 * w))).toFloat()
        }
        val sum = weights.sum()
        for (i in weights.indices) weights[i] /= sum
        weights
    }

    fun sample(data: FloatArray, index: Int, remainder: Int): Float {
        val phase = remainder * phases / targetRate
        val weights = kernels[phase]
        var sum = 0f
        val start = index - radius
        if (phase == 0) {
            sum = data[index] * weights[radius]
            for (i in 0 until radius) sum += (data[start + i] + data[index + radius - i]) * weights[i]
        } else {
            for (i in weights.indices) sum += data[start + i] * weights[i]
        }
        return sum
    }

    private tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
}
