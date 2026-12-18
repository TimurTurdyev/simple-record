package dev.timurt.simplerecord.transcription.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class ResamplerTest {
    private fun tone(hz: Double, rate: Int, seconds: Double) =
        FloatArray((rate * seconds).toInt()) { (0.5 * sin(2 * PI * hz * it / rate)).toFloat() }

    /** Fed in uneven chunks, the way a decoder hands them out. */
    private fun run(input: FloatArray, inRate: Int, outRate: Int): FloatArray {
        val r = Resampler(inRate, outRate)
        val parts = ArrayList<FloatArray>()
        var i = 0
        var size = 1000
        while (i < input.size) {
            val end = minOf(input.size, i + size)
            parts += r.process(input.copyOfRange(i, end))
            i = end
            size = if (size == 1000) 2048 else 1000
        }
        parts += r.flush()
        return parts.fold(FloatArray(0)) { acc, p -> acc + p }
    }

    private fun rms(x: FloatArray, from: Int, to: Int): Double {
        var sum = 0.0
        for (i in from until to) sum += x[i].toDouble() * x[i]
        return sqrt(sum / (to - from))
    }

    /** Frequency from the zero crossings in the middle, away from the edges. */
    private fun frequency(x: FloatArray, rate: Int): Double {
        val from = x.size / 10
        val to = x.size - x.size / 10
        var crossings = 0
        for (i in from + 1 until to) if ((x[i - 1] < 0) != (x[i] < 0)) crossings++
        return crossings / 2.0 / ((to - from).toDouble() / rate)
    }

    @Test
    fun `44_1 to 16 kHz keeps a speech tone and the length`() {
        val input = tone(1_000.0, 44_100, 2.0)
        val out = run(input, 44_100, 16_000)
        assertTrue("length ${out.size}", abs(out.size - 32_000) <= 2)
        assertEquals(1_000.0, frequency(out, 16_000), 5.0)
        assertEquals(0.5 / sqrt(2.0), rms(out, 1_000, out.size - 1_000), 0.01)
    }

    @Test
    fun `tone above the new Nyquist is filtered out, not folded into speech`() {
        val out = run(tone(10_000.0, 44_100, 1.0), 44_100, 16_000)
        val level = rms(out, 1_000, out.size - 1_000)
        assertTrue("10 kHz left at $level", level < 0.5 / sqrt(2.0) * 0.01)
    }

    @Test
    fun `8 to 48 kHz upsamples without losing the tone`() {
        val out = run(tone(1_000.0, 8_000, 1.0), 8_000, 48_000)
        assertTrue("length ${out.size}", abs(out.size - 48_000) <= 6)
        assertEquals(1_000.0, frequency(out, 48_000), 5.0)
        assertEquals(0.5 / sqrt(2.0), rms(out, 3_000, out.size - 3_000), 0.01)
    }
}
