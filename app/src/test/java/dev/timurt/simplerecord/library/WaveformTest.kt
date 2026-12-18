package dev.timurt.simplerecord.library

import dev.timurt.simplerecord.library.player.Waveform
import org.junit.Assert.assertEquals
import org.junit.Test

class WaveformTest {
    /** [pattern]: one char per 50 ms step, '#' speech, '.' noise floor. */
    private fun wave(pattern: String) = Waveform(FloatArray(pattern.length) { if (pattern[it] == '#') 0.2f else 0.01f })

    @Test
    fun skipsLongPausesKeepingMargins() {
        // 1 s speech, 2 s pause, 1 s speech.
        val w = wave("#".repeat(20) + ".".repeat(40) + "#".repeat(20))
        assertEquals(listOf(1250L until 2750L), w.silences())
    }

    @Test
    fun keepsPausesShorterThanASecond() {
        val w = wave("#".repeat(20) + ".".repeat(19) + "#".repeat(20) + ".".repeat(20) + "#".repeat(20))
        assertEquals(listOf(2950L + 250 until 3950L - 250), w.silences())
    }

    @Test
    fun leavesTheTailAlone() {
        val w = wave("#".repeat(20) + ".".repeat(100))
        assertEquals(emptyList<LongRange>(), w.silences())
    }

    @Test
    fun continuousSpeechHasNoSilence() {
        // Louder and quieter syllables, never a pause.
        val w = Waveform(FloatArray(200) { if (it % 3 == 0) 0.05f else 0.3f })
        assertEquals(emptyList<LongRange>(), w.silences())
    }
}
