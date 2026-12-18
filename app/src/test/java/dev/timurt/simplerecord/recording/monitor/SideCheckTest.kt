package dev.timurt.simplerecord.recording.monitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SideCheckTest {
    private val check = SideCheck(windowMs = 1_000)
    private val zero = 0f
    private val voice = 0.2f
    private val noise = 0.001f

    private fun feed(seconds: Int, left: Float, right: Float, diff: Float = maxOf(left, right)) =
        repeat(seconds * 50) { check.feed(left, right, diff, 20) }

    @Test
    fun `call with both sides`() {
        feed(5, voice, noise)
        feed(5, noise, voice)
        assertEquals(SideVerdict.Both, check.verdict())
        assertFalse(check.oneSideSilent)
    }

    @Test
    fun `identical channels are told apart from two sides`() {
        feed(5, voice, voice, diff = 0f)
        assertEquals(SideVerdict.Identical, check.verdict())
    }

    @Test
    fun `right channel at zero the whole call`() {
        feed(5, voice, zero)
        assertEquals(SideVerdict.OnlyLeft, check.verdict())
        assertTrue(check.oneSideSilent)
    }

    @Test
    fun `left channel at zero the whole call`() {
        feed(5, zero, voice)
        assertEquals(SideVerdict.OnlyRight, check.verdict())
    }

    @Test
    fun `no sound at all`() {
        feed(5, zero, zero, diff = 0f)
        assertEquals(SideVerdict.Silent, check.verdict())
        assertFalse(check.oneSideSilent)
    }

    @Test
    fun `side lost in the middle warns live and recovers`() {
        feed(2, voice, noise)
        assertFalse(check.oneSideSilent)
        var changes = 0
        repeat(2 * 50) { if (check.feed(voice, zero, voice, 20)) changes++ }
        assertTrue(check.oneSideSilent)
        repeat(50) { if (check.feed(voice, noise, voice, 20)) changes++ }
        assertFalse(check.oneSideSilent)
        assertEquals(2, changes)
        assertEquals(SideVerdict.Both, check.verdict())
    }
}
