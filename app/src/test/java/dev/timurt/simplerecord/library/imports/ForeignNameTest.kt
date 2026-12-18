package dev.timurt.simplerecord.library.imports

import dev.timurt.simplerecord.detection.CallDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class ForeignNameTest {
    private val moscow = TimeZone.getTimeZone("Europe/Moscow")

    private fun at(text: String, zone: TimeZone = moscow): Long =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = zone }.parse(text)!!.time

    @Test
    fun `honor and huawei`() {
        assertEquals(
            ForeignCall(at("2026-07-19 09:30:15"), "+33612345678", null),
            ForeignName.parse("+33612345678_20260719093015.m4a", moscow),
        )
        assertEquals(
            ForeignCall(at("2026-07-19 09:30:15"), "+33612345678", "JohnDoe"),
            ForeignName.parse("JohnDoe@+33612345678_20260719093015.m4a", moscow),
        )
        assertEquals("Иван Петров", ForeignName.parse("Иван Петров@89990001234_20260719093015.amr", moscow).name)
    }

    @Test
    fun `bcr keeps its own time zone and direction`() {
        val call = ForeignName.parse("20230414_215701.088-0400_out_sim2_12345678900_John_Doe.oga", moscow)
        assertEquals(at("2023-04-14 21:57:01", TimeZone.getTimeZone("GMT-04:00")) + 88, call.startedAtMs)
        assertEquals("12345678900", call.number)
        assertEquals("John Doe", call.name)
        assertEquals(CallDirection.Outgoing, call.direction)
        assertEquals(CallDirection.Incoming, ForeignName.parse("20230414_215701.088+0300_in.oga").direction)
    }

    @Test
    fun `xiaomi and samsung`() {
        assertEquals(
            ForeignCall(at("2026-07-19 09:30:15"), "+79000001234", "Анна"),
            ForeignName.parse("Анна(+79000001234)_20260719093015.mp3", moscow),
        )
        assertEquals(
            ForeignCall(at("2026-07-19 09:30:15"), null, "John Doe"),
            ForeignName.parse("Call recording John Doe_260719_093015.m4a", moscow),
        )
        assertEquals("+79000001234", ForeignName.parse("Call recording +79000001234_260719_093015.m4a", moscow).number)
    }

    @Test
    fun `any name with a time stamp and a number`() {
        val call = ForeignName.parse("Recording 2026-07-19 09-30-15 from 89990001234.wav", moscow)
        assertEquals(at("2026-07-19 09:30:15"), call.startedAtMs)
        assertEquals("89990001234", call.number)
        val stampOnly = ForeignName.parse("call_20260719093015.aac", moscow)
        assertEquals(at("2026-07-19 09:30:15"), stampOnly.startedAtMs)
        assertNull(stampOnly.number)
    }

    @Test
    fun `nothing usable`() {
        assertEquals(ForeignCall(), ForeignName.parse("voice note.m4a", moscow))
        // Fourteen digits that are no date stay a number at best, never a time.
        assertNull(ForeignName.parse("20261399999999.m4a", moscow).startedAtMs)
        // A date with a counter is not a number either.
        assertNull(ForeignName.parse("AUD_20231010_0001.m4a", moscow).number)
    }
}
