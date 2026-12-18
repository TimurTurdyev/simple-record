package dev.timurt.simplerecord.transcription

import dev.timurt.simplerecord.transcription.voice.VoiceCheck
import dev.timurt.simplerecord.transcription.voice.VoiceCheck.Verdict
import dev.timurt.simplerecord.transcription.voice.VoicePrint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class VoiceCheckTest {
    // Unit vectors in a plane: the angle sets the similarity, cos(a).
    private fun print(key: String, number: String?, angle: Double, seconds: Double = 30.0) =
        VoicePrint(key, number, floatArrayOf(cos(angle).toFloat(), sin(angle).toFloat(), 0f), seconds)

    private val mama = listOf(print("m1", "+1", 0.0), print("m2", "+1", 0.1))
    private val son = listOf(print("s1", "+2", 1.4))

    @Test
    fun `the usual voice of a number passes`() {
        assertTrue(VoiceCheck.verdict(print("now", "+1", 0.2), mama + son) is Verdict.Same)
    }

    @Test
    fun `another voice from a known number is flagged`() {
        val v = VoiceCheck.verdict(print("now", "+1", 1.2), mama)
        assertTrue(v is Verdict.NotSame)
        assertEquals(2, (v as Verdict.NotSame).calls)
    }

    @Test
    fun `a new number with a known voice names whose it is like`() {
        assertEquals("+1", (VoiceCheck.verdict(print("now", "+9", 0.05), mama + son) as Verdict.LooksLike).number)
    }

    @Test
    fun `too little speech or no history says nothing`() {
        assertNull(VoiceCheck.verdict(print("now", "+1", 1.2, seconds = 3.0), mama))
        assertNull(VoiceCheck.verdict(print("now", "+1", 1.2), listOf(print("m1", "+1", 0.0, seconds = 5.0))))
    }
}
