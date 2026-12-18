package dev.timurt.simplerecord.stats

import dev.timurt.simplerecord.detection.CallDirection
import java.util.Calendar
import java.util.TimeZone

enum class StatsPeriod(val days: Int?) { Week(7), Month(30), All(null) }

data class Bucket(val startMs: Long, val incoming: Int, val outgoing: Int, val other: Int) {
    val total get() = incoming + outgoing + other
}

/** One recorded file as far as statistics care; parts of a call share [startMs] and [number]. */
data class CallPiece(val startMs: Long, val number: String?, val direction: CallDirection, val durationMs: Long?, val bytes: Long)

data class NumberStat(val number: String?, val calls: Int, val talkMs: Long)

data class Stats(
    val calls: Int,
    val incoming: Int,
    val outgoing: Int,
    val other: Int,
    val talkMs: Long,
    val bytes: Long,
    val buckets: List<Bucket>,
    /** 1 for daily buckets, 7 for weekly ones. */
    val bucketDays: Int,
    val top: List<NumberStat>,
) {
    val averageMs: Long get() = if (calls == 0) 0 else talkMs / calls
}

object StatsCalculator {
    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val MAX_WEEKS = 12
    private const val TOP_SIZE = 5

    private class Call(val startMs: Long, val number: String?, val direction: CallDirection, var talkMs: Long, var bytes: Long)

    fun compute(pieces: List<CallPiece>, period: StatsPeriod, nowMs: Long, zone: TimeZone = TimeZone.getDefault()): Stats {
        // Voice notes are not calls.
        val calls = mergeParts(pieces.filter { it.direction != CallDirection.Memo })
        val todayStart = startOfDay(nowMs, zone)

        val (bucketDays, bucketCount) = when (val days = period.days) {
            null -> {
                val earliest = calls.minOfOrNull { it.startMs } ?: nowMs
                val weeks = ((todayStart - startOfDay(earliest, zone)) / (7 * DAY_MS) + 1).toInt().coerceIn(1, MAX_WEEKS)
                7 to weeks
            }
            else -> 1 to days
        }
        val firstBucketStart = shiftDays(todayStart, -(bucketDays * bucketCount - 1), zone)
        val periodStart = if (period.days == null) Long.MIN_VALUE else firstBucketStart
        val inPeriod = calls.filter { it.startMs >= periodStart && it.startMs < shiftDays(todayStart, 1, zone) }

        val counts = Array(bucketCount) { IntArray(3) }
        for (call in inPeriod) {
            if (call.startMs < firstBucketStart) continue
            val dayIndex = daysBetween(firstBucketStart, startOfDay(call.startMs, zone), zone)
            val index = (dayIndex / bucketDays).coerceIn(0, bucketCount - 1)
            counts[index][slot(call.direction)]++
        }
        val buckets = counts.mapIndexed { i, c ->
            Bucket(shiftDays(firstBucketStart, i * bucketDays, zone), c[0], c[1], c[2])
        }

        val top = inPeriod.groupBy { it.number }
            .map { (number, list) -> NumberStat(number, list.size, list.sumOf { it.talkMs }) }
            .sortedWith(compareByDescending<NumberStat> { it.calls }.thenByDescending { it.talkMs })
            .take(TOP_SIZE)

        return Stats(
            calls = inPeriod.size,
            incoming = inPeriod.count { it.direction == CallDirection.Incoming },
            outgoing = inPeriod.count { it.direction == CallDirection.Outgoing },
            other = inPeriod.count { it.direction == CallDirection.Unknown },
            talkMs = inPeriod.sumOf { it.talkMs },
            bytes = inPeriod.sumOf { it.bytes },
            buckets = buckets,
            bucketDays = bucketDays,
            top = top,
        )
    }

    /** Parts and interrupted pieces of one call share its start time and number. */
    private fun mergeParts(pieces: List<CallPiece>): List<Call> {
        val byCall = LinkedHashMap<String, Call>()
        for (piece in pieces) {
            val key = "${piece.startMs}|${piece.number}"
            val call = byCall.getOrPut(key) { Call(piece.startMs, piece.number, piece.direction, 0, 0) }
            call.talkMs += piece.durationMs ?: 0
            call.bytes += piece.bytes
        }
        return byCall.values.toList()
    }

    private fun slot(direction: CallDirection) = when (direction) {
        CallDirection.Incoming -> 0
        CallDirection.Outgoing -> 1
        CallDirection.Unknown, CallDirection.Memo -> 2
    }

    private fun startOfDay(ms: Long, zone: TimeZone): Long = Calendar.getInstance(zone).run {
        timeInMillis = ms
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        timeInMillis
    }

    private fun shiftDays(dayStart: Long, days: Int, zone: TimeZone): Long = Calendar.getInstance(zone).run {
        timeInMillis = dayStart
        add(Calendar.DAY_OF_YEAR, days)
        timeInMillis
    }

    /** Calendar days, so a DST change does not shift a call into the wrong bucket. */
    private fun daysBetween(fromDayStart: Long, toDayStart: Long, zone: TimeZone): Int {
        var days = ((toDayStart - fromDayStart) / DAY_MS).toInt()
        while (shiftDays(fromDayStart, days, zone) > toDayStart) days--
        while (shiftDays(fromDayStart, days + 1, zone) <= toDayStart) days++
        return days
    }
}
