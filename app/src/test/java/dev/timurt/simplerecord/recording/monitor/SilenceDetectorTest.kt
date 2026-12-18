package dev.timurt.simplerecord.recording.monitor

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SilenceDetectorTest {
    private val quietLine = 0.002f
    private val zeros = 0f

    @Test
    fun quietButLiveLineIsNotAnAlarm() {
        val d = SilenceDetector(windowMs = 20_000)
        repeat(60) { d.feed(quietLine, 1_000) }
        assertFalse(d.silent)
    }

    @Test
    fun zerosForTheWholeWindowRaiseAndSoundClearsIt() {
        val d = SilenceDetector(windowMs = 20_000)
        repeat(19) { assertFalse(d.feed(zeros, 1_000)) }
        assertTrue("changed at 20 s", d.feed(zeros, 1_000))
        assertTrue(d.silent)
        assertTrue("sound is back", d.feed(0.2f, 20))
        assertFalse(d.silent)
    }

    @Test
    fun aShortGapResetsTheCount() {
        val d = SilenceDetector(windowMs = 20_000)
        repeat(15) { d.feed(zeros, 1_000) }
        d.feed(quietLine, 20)
        repeat(15) { d.feed(zeros, 1_000) }
        assertFalse(d.silent)
    }
}
