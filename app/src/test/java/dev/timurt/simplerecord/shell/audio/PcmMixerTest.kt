package dev.timurt.simplerecord.shell.audio

import dev.timurt.simplerecord.shell.ShellContract
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PcmMixerTest {
    private val frames = 4

    private fun block(vararg values: Int) = ShortArray(values.size) { values[it].toShort() }

    @Test
    fun `one stereo source passes as is`() {
        val mixer = PcmMixer(leftChannels = 2, hasRight = false)
        val stereo = block(1, -1, 2, -2, 3, -3, 4, -4)
        val out = ShortArray(frames * 2)
        assertEquals(0, mixer.mix(stereo, frames, out))
        assertArrayEquals(stereo, out)
        assertEquals(2, mixer.channels)
    }

    @Test
    fun `two mono sources interleave once the right side has a cushion`() {
        val mixer = PcmMixer(leftChannels = 1, hasRight = true)
        mixer.pushRight(block(10, 11, 12, 13), frames)
        mixer.pushRight(block(20, 21, 22, 23), frames)
        val out = ShortArray(frames * 2)
        assertEquals(0, mixer.mix(block(1, 2, 3, 4), frames, out))
        assertArrayEquals(block(1, 10, 2, 11, 3, 12, 4, 13), out)
        assertEquals(0, mixer.mix(block(5, 6, 7, 8), frames, out))
        assertArrayEquals(block(5, 20, 6, 21, 7, 22, 8, 23), out)
    }

    @Test
    fun `short right block is padded with zeros and the sides stay aligned`() {
        val mixer = PcmMixer(leftChannels = 1, hasRight = true)
        mixer.pushRight(block(10, 11, 12, 13, 14, 15, 16, 17), 8)
        val out = ShortArray(frames * 2)
        mixer.mix(block(1, 2, 3, 4), frames, out)
        mixer.pushRight(block(18, 19), 2)
        assertEquals(0, mixer.mix(block(5, 6, 7, 8), frames, out))
        assertArrayEquals(block(5, 14, 6, 15, 7, 16, 8, 17), out)
        assertEquals(ShellContract.PCM_FLAG_GAP, mixer.mix(block(9, 9, 9, 9), frames, out))
        assertArrayEquals(block(9, 18, 9, 19, 9, 0, 9, 0), out)
    }

    @Test
    fun `silent right side gives zeros, never stale audio`() {
        val mixer = PcmMixer(leftChannels = 1, hasRight = true)
        val out = ShortArray(frames * 2)
        repeat(3) {
            assertEquals(ShellContract.PCM_FLAG_GAP, mixer.mix(block(1, 2, 3, 4), frames, out))
            assertArrayEquals(block(1, 0, 2, 0, 3, 0, 4, 0), out)
        }
    }

    @Test
    fun `right side running ahead loses its oldest samples`() {
        val mixer = PcmMixer(leftChannels = 1, hasRight = true)
        repeat(10) { i -> mixer.pushRight(ShortArray(frames) { (100 + i).toShort() }, frames) }
        val out = ShortArray(frames * 2)
        mixer.mix(block(1, 2, 3, 4), frames, out)
        assertArrayEquals(block(1, 108, 2, 108, 3, 108, 4, 108), out)
        assertEquals(8L * frames, mixer.droppedRight)
    }
}
