package dev.timurt.simplerecord.transcription.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

class DecimatorTest {
    private fun sine(freq: Double, rate: Int, n: Int) = FloatArray(n) { (0.5 * sin(2 * PI * freq * it / rate)).toFloat() }

    private fun rms(x: FloatArray, skip: Int) = sqrt(x.drop(skip).sumOf { it.toDouble() * it } / (x.size - skip))

    @Test
    fun speechPassesAndAliasesAreCut() {
        val speech = Decimator(3).process(sine(1000.0, 48_000, 48_000))
        val alias = Decimator(3).process(sine(12_000.0, 48_000, 48_000))
        assertEquals(16_000, speech.size)
        assertEquals(0.5 / sqrt(2.0), rms(speech, 100), 0.01)
        assertTrue("12 kHz would fold to 4 kHz", rms(alias, 100) < 0.005)
    }

    @Test
    fun chunkBoundariesDoNotChangeOutput() {
        val input = sine(700.0, 48_000, 10_000)
        val whole = Decimator(3).process(input)
        val d = Decimator(3)
        val pieces = listOf(0, 1, 5, 333, 4000, 7001, 10_000).zipWithNext().flatMap { (a, b) -> d.process(input.copyOfRange(a, b)).toList() }
        assertArrayEquals(whole, pieces.toFloatArray(), 1e-6f)
    }
}
