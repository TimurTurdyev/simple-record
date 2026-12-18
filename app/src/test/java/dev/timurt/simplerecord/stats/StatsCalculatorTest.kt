package dev.timurt.simplerecord.stats

import dev.timurt.simplerecord.detection.CallDirection
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class StatsCalculatorTest {
    private val zone = TimeZone.getTimeZone("Europe/Moscow")
    private val now = at(2026, Calendar.OCTOBER, 19, 18, 0)

    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int): Long =
        Calendar.getInstance(zone).apply { clear(); set(y, m, d, h, min) }.timeInMillis

    private fun rec(start: Long, dir: CallDirection, number: String?, durationMs: Long?, size: Long = 1000) =
        CallPiece(start, number, dir, durationMs, size)

    @Test
    fun `parts of one call count once and their talk time adds up`() {
        val start = at(2026, Calendar.OCTOBER, 19, 14, 10)
        val stats = StatsCalculator.compute(
            listOf(rec(start, CallDirection.Incoming, "+7001", 12_000), rec(start, CallDirection.Incoming, "+7001", 31_000)),
            StatsPeriod.Week, now, zone,
        )
        assertEquals(1, stats.calls)
        assertEquals(43_000, stats.talkMs)
        assertEquals(2000, stats.bytes)
        assertEquals(1, stats.buckets.last().incoming)
    }

    @Test
    fun `daily buckets end today and drop calls outside the period`() {
        val recs = listOf(
            rec(at(2026, Calendar.OCTOBER, 19, 9, 0), CallDirection.Outgoing, "+7001", 10_000),
            rec(at(2026, Calendar.OCTOBER, 13, 9, 0), CallDirection.Incoming, "+7002", 10_000),
            rec(at(2026, Calendar.OCTOBER, 12, 23, 59), CallDirection.Incoming, "+7003", 10_000),
        )
        val stats = StatsCalculator.compute(recs, StatsPeriod.Week, now, zone)
        assertEquals(7, stats.buckets.size)
        assertEquals(at(2026, Calendar.OCTOBER, 13, 0, 0), stats.buckets.first().startMs)
        assertEquals(2, stats.calls)
        assertEquals(1, stats.buckets.first().incoming)
        assertEquals(1, stats.buckets.last().outgoing)
    }

    @Test
    fun `all time is bucketed by week and keeps every call`() {
        val recs = listOf(
            rec(at(2026, Calendar.OCTOBER, 19, 9, 0), CallDirection.Outgoing, "+7001", 1_000),
            rec(at(2026, Calendar.SEPTEMBER, 1, 9, 0), CallDirection.Incoming, "+7001", 1_000),
        )
        val stats = StatsCalculator.compute(recs, StatsPeriod.All, now, zone)
        assertEquals(7, stats.bucketDays)
        assertEquals(2, stats.calls)
        assertEquals(stats.calls, stats.buckets.sumOf { it.total })
    }

    @Test
    fun `top numbers by calls then talk time, unknown duration counts as zero`() {
        val t = at(2026, Calendar.OCTOBER, 18, 10, 0)
        val recs = listOf(
            rec(t, CallDirection.Incoming, "+7001", 5_000),
            rec(t + 3_600_000, CallDirection.Incoming, "+7001", null),
            rec(t + 7_200_000, CallDirection.Outgoing, "+7002", 100_000),
        )
        val stats = StatsCalculator.compute(recs, StatsPeriod.Month, now, zone)
        assertEquals(listOf("+7001", "+7002"), stats.top.map { it.number })
        assertEquals(5_000, stats.top.first().talkMs)
        assertEquals(35_000, stats.averageMs)
    }
}
