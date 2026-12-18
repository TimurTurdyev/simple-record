package dev.timurt.simplerecord.transcription

import dev.timurt.simplerecord.transcription.audio.Downmix
import org.junit.Assert.assertArrayEquals
import org.junit.Test

class DownmixTest {
    private fun stereo(vararg lr: Float) = lr.toList().toFloatArray()

    @Test
    fun sameSoundInBothChannelsStaysAsIs() {
        val mono = Downmix.toMono(stereo(0.2f, 0.2f, -0.4f, -0.4f, 0.1f, 0.1f), 3, 2)
        assertArrayEquals(floatArrayOf(0.2f, -0.4f, 0.1f), mono, 1e-6f)
    }

    @Test
    fun oneSidePerChannelKeepsFullLevel() {
        // Left speaks while right is silent, then the other way round.
        val mono = Downmix.toMono(stereo(0.3f, 0f, -0.3f, 0f, 0f, 0.5f, 0f, -0.5f), 4, 2)
        assertArrayEquals(floatArrayOf(0.3f, -0.3f, 0.5f, -0.5f), mono, 1e-6f)
    }

    @Test
    fun overlappingSidesDoNotOverflow() {
        val mono = Downmix.toMono(stereo(0.9f, 0.1f, 0.8f, 0.7f), 2, 2)
        assertArrayEquals(floatArrayOf(1f, 1f), mono, 1e-6f)
    }

    @Test
    fun monoPassesThrough() {
        assertArrayEquals(floatArrayOf(0.1f, 0.2f), Downmix.toMono(floatArrayOf(0.1f, 0.2f, 9f), 2, 1), 1e-6f)
    }
}
