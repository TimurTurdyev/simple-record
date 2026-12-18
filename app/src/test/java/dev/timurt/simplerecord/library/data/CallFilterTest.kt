package dev.timurt.simplerecord.library.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

class CallFilterTest {
    private val moscow = ZoneId.of("Europe/Moscow")
    private fun at(text: String) = LocalDateTime.parse(text).atZone(moscow).toInstant().toEpochMilli()
    private val now = at("2026-10-19T00:30:00")
    private val today = LocalDate.parse("2026-10-19")
    private fun d(text: String) = LocalDate.parse(text)

    @Test
    fun todayStartsAtLocalMidnight() {
        val range = CallFilter(period = Period.Today).range(now, moscow)!!
        assertTrue(at("2026-10-19T00:00:00") in range)
        assertFalse("23:59 yesterday is not today", at("2026-10-18T23:59:59") in range)
        assertFalse(at("2026-10-20T00:00:00") in range)
    }

    @Test
    fun calendarPeriods() {
        assertEquals(d("2026-10-13") to today, Period.Week.days(today))
        assertEquals(d("2026-10-01") to today, Period.ThisMonth.days(today))
        assertEquals(d("2026-09-01") to d("2026-09-30"), Period.LastMonth.days(today))
        assertEquals(d("2026-08-01") to today, Period.ThreeMonths.days(today))
        assertEquals(d("2026-01-01") to today, Period.ThisYear.days(today))
        assertEquals(d("2025-12-01") to d("2025-12-31"), Period.LastMonth.days(d("2026-01-10")))
    }

    @Test
    fun monthsAndDaysIncludeBothEndsInAnyOrder() {
        assertEquals(d("2026-08-01") to d("2026-10-31"), Period.Months(YearMonth.of(2026, 10), YearMonth.of(2026, 8)).days(today))
        val range = CallFilter(period = Period.Days(d("2026-10-15"), d("2026-10-13"))).range(now, moscow)!!
        assertTrue(at("2026-10-13T00:00:00") in range)
        assertTrue(at("2026-10-15T23:59:59") in range)
        assertFalse(at("2026-10-16T00:00:00") in range)
    }

    @Test
    fun typedDates() {
        assertEquals(d("2026-08-01"), DateInput.parse("010826", isEnd = false))
        assertEquals(d("2026-08-01"), DateInput.parse("0826", isEnd = false))
        assertEquals(d("2026-02-28"), DateInput.parse("0226", isEnd = true))
        assertNull(DateInput.parse("310226", isEnd = false))
        assertNull(DateInput.parse("1326", isEnd = false))
        assertNull(DateInput.parse("08", isEnd = false))
        assertEquals("01.08.26", DateInput.format("010826"))
    }
}
