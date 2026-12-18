package dev.timurt.simplerecord.library

import dev.timurt.simplerecord.detection.CallDirection
import dev.timurt.simplerecord.detection.CallInfo
import dev.timurt.simplerecord.library.data.RecordingName
import dev.timurt.simplerecord.recording.output.RecordingNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingNameTest {

    @Test
    fun `names written by the app parse back`() {
        val call = CallInfo("+79990004567", CallDirection.Incoming, 1_760_000_000_000L)
        val parsed = RecordingName.parse(RecordingNames.forCall(call, part = 1))!!
        assertEquals(CallDirection.Incoming, parsed.direction)
        assertEquals("+79990004567", parsed.number)
        assertEquals(1, parsed.part)
        assertEquals(call.startedAtMs / 1000, parsed.startedAtMs!! / 1000)
    }

    @Test
    fun `part and incomplete markers are recognised`() {
        val name = RecordingNames.incomplete("2026-10-19_16-13-11_out_+79000007788_part2.ogg")
        val parsed = RecordingName.parse(name)!!
        assertEquals(2, parsed.part)
        assertTrue(parsed.incomplete)
        assertEquals(CallDirection.Outgoing, parsed.direction)
    }

    @Test
    fun `unknown number and foreign files`() {
        assertNull(RecordingName.parse("2026-10-19_16-13-11_call_unknown.ogg")!!.number)
        assertNull(RecordingName.parse("voice note.ogg"))
        assertNull(RecordingName.parse("2026-10-19_16-13-11_out_+7.m4a"))
    }

    @Test
    fun `dictaphone names round trip without a number`() {
        val memo = CallInfo(number = null, direction = CallDirection.Memo, startedAtMs = 1_792_400_000_000L)
        val name = RecordingNames.forCall(memo, part = 2)
        assertTrue(name.matches(Regex("""\d{4}-\d{2}-\d{2}_\d{2}-\d{2}-\d{2}_memo_part2\.ogg""")))
        val parsed = RecordingName.parse(RecordingNames.incomplete(name))!!
        assertEquals(CallDirection.Memo, parsed.direction)
        assertNull(parsed.number)
        assertEquals(2, parsed.part)
        assertTrue(parsed.incomplete)
    }
}
