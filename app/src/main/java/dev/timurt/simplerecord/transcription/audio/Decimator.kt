package dev.timurt.simplerecord.transcription.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Streaming low-pass filter and downsampler by an integer [factor]; keeps state between chunks. */
class Decimator(private val factor: Int, taps: Int = 16 * factor + 1) {
    private val coeffs = FloatArray(if (factor == 1) 1 else taps)
    private var tail = FloatArray(coeffs.size - 1)
    private var phase = 0

    init {
        require(factor >= 1)
        if (factor == 1) {
            coeffs[0] = 1f
        } else {
            // Cutoff a little below the new Nyquist so speech up to ~7 kHz survives at 16 kHz.
            val cutoff = 0.45 / factor
            val mid = (taps - 1) / 2.0
            var sum = 0.0
            val h = DoubleArray(taps) { n ->
                val x = n - mid
                val sinc = if (x == 0.0) 2 * cutoff else sin(2 * PI * cutoff * x) / (PI * x)
                val window = 0.42 - 0.5 * cos(2 * PI * n / (taps - 1)) + 0.08 * cos(4 * PI * n / (taps - 1))
                sinc * window
            }
            h.forEach { sum += it }
            h.forEachIndexed { i, v -> coeffs[i] = (v / sum).toFloat() }
        }
    }

    fun process(input: FloatArray): FloatArray {
        if (factor == 1) return input
        val buf = FloatArray(tail.size + input.size)
        tail.copyInto(buf)
        input.copyInto(buf, tail.size)
        val out = FloatArray(maxOf(0, (buf.size - tail.size - phase + factor - 1) / factor))
        var p = tail.size + phase
        var n = 0
        val h = coeffs
        while (p < buf.size) {
            var acc = 0f
            var k = 0
            var i = p
            while (k < h.size) {
                acc += h[k] * buf[i]
                k++
                i--
            }
            out[n++] = acc
            p += factor
        }
        phase = p - buf.size
        tail = buf.copyOfRange(buf.size - tail.size, buf.size)
        return if (n == out.size) out else out.copyOf(n)
    }
}
