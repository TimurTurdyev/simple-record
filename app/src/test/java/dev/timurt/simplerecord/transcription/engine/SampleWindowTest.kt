package dev.timurt.simplerecord.transcription.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class SampleWindowTest {
    @Test
    fun sliceIsClampedToWhatIsStillHeld() {
        val w = SampleWindow(4)
        w.append(floatArrayOf(0f, 1f, 2f))
        w.append(floatArrayOf(3f, 4f, 5f))
        assertArrayEquals(floatArrayOf(2f, 3f, 4f, 5f), w.slice(0, 100), 0f)
        assertArrayEquals(floatArrayOf(3f, 4f), w.slice(3, 5), 0f)
        assertArrayEquals(floatArrayOf(), w.slice(6, 9), 0f)
        w.append(floatArrayOf(6f, 7f, 8f, 9f, 10f))
        assertArrayEquals(floatArrayOf(7f, 8f, 9f, 10f), w.slice(0, 100), 0f)
    }
}
