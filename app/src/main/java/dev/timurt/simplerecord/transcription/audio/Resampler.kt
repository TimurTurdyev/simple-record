package dev.timurt.simplerecord.transcription.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/**
 * Streaming band-limited resampler for any rate pair, mono. Windowed sinc with the cutoff below the lower Nyquist,
 * so downsampling does not fold high tones into speech. Keeps state between chunks; [flush] gives the tail.
 */
class Resampler(inRate: Int, outRate: Int, zeroCrossings: Int = 16) {
    private val step = inRate.toDouble() / outRate
    /** Taps on each side of the output position, in input samples. */
    private val half: Int
    private val table: FloatArray
    private val tableScale: Double

    private var history: FloatArray
    private var time: Double

    init {
        require(inRate > 0 && outRate > 0)
        // Cycles per input sample, a little below the Nyquist of the slower side.
        val cutoff = 0.5 * min(1.0, outRate.toDouble() / inRate) * GUARD
        half = ceil(zeroCrossings / (2 * cutoff)).toInt()
        tableScale = TABLE_RES.toDouble()
        table = FloatArray(half * TABLE_RES + 2) { i ->
            val x = i / tableScale
            if (x >= half) 0f else (sinc(2 * cutoff * x) * 2 * cutoff * blackman(x / half)).toFloat()
        }
        // Zeros before the start put the first output exactly on the first input sample.
        history = FloatArray(half)
        time = half.toDouble()
    }

    fun process(input: FloatArray): FloatArray {
        val buf = FloatArray(history.size + input.size)
        history.copyInto(buf)
        input.copyInto(buf, history.size)
        val count = maxOf(0, ceil((buf.size - half - time) / step).toInt())
        val out = FloatArray(count)
        var n = 0
        while (n < count) {
            val center = floor(time).toInt()
            if (center + half >= buf.size) break
            var acc = 0.0
            for (k in center - half + 1..center + half) acc += buf[k] * kernel(abs(time - k))
            out[n++] = acc.toFloat()
            time += step
        }
        val keepFrom = (floor(time).toInt() - half + 1).coerceIn(0, buf.size)
        history = buf.copyOfRange(keepFrom, buf.size)
        time -= keepFrom
        return if (n == count) out else out.copyOf(n)
    }

    /** The last samples, which wait for input after them. */
    fun flush(): FloatArray = process(FloatArray(half))

    private fun kernel(x: Double): Float {
        val pos = x * tableScale
        val i = pos.toInt()
        if (i >= table.size - 1) return 0f
        val frac = (pos - i).toFloat()
        return table[i] + (table[i + 1] - table[i]) * frac
    }

    private fun sinc(u: Double) = if (u == 0.0) 1.0 else sin(PI * u) / (PI * u)

    private fun blackman(r: Double) = 0.42 + 0.5 * cos(PI * r) + 0.08 * cos(2 * PI * r)

    private companion object {
        const val GUARD = 0.9
        const val TABLE_RES = 512
    }
}
