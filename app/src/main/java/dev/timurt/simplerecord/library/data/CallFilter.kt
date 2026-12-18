package dev.timurt.simplerecord.library.data

import dev.timurt.simplerecord.detection.CallDirection
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

sealed interface Period {
    data object All : Period
    data object Today : Period
    data object Week : Period
    data object Month : Period
    data object ThisMonth : Period
    data object LastMonth : Period

    /** This month and the two before it. */
    data object ThreeMonths : Period
    data object ThisYear : Period

    /** Whole months, both ends included. */
    data class Months(val from: YearMonth, val to: YearMonth) : Period

    /** Whole days, both ends included. */
    data class Days(val from: LocalDate, val to: LocalDate) : Period
}

data class CallFilter(
    val direction: CallDirection? = null,
    val period: Period = Period.All,
    val transcribedOnly: Boolean = false,
    val interruptedOnly: Boolean = false,
    val spamOnly: Boolean = false,
    val starredOnly: Boolean = false,
    /** null shows both; true only voice notes, false only calls. */
    val memos: Boolean? = null,
) {
    val isActive: Boolean get() = this != CallFilter()

    /** Start inclusive, end exclusive, in epoch ms; null for no limit. */
    fun range(nowMs: Long, zone: ZoneId): LongRange? {
        val (from, to) = period.days(Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()) ?: return null
        fun start(day: LocalDate) = day.atStartOfDay(zone).toInstant().toEpochMilli()
        return start(from) until start(to.plusDays(1))
    }

    /** Spam stays out of sight unless asked for, when [hideSpam] is on. */
    fun matches(call: CallEntry, range: LongRange?, transcribed: Boolean, spam: Boolean, starred: Boolean, hideSpam: Boolean): Boolean =
        (direction == null || call.info?.direction == direction) &&
            (memos == null || (call.info?.direction == CallDirection.Memo) == memos) &&
            (range == null || call.startMs in range) &&
            (!transcribedOnly || transcribed) &&
            (!interruptedOnly || call.interrupted) &&
            (!starredOnly || starred) &&
            (if (spamOnly) spam else !(hideSpam && spam))
}

/** Who is on the other end: the contact's name, so all their numbers go together, or the bare number. */
fun personOf(call: CallEntry, names: Map<String, String>): String? =
    call.info?.number?.takeIf { it.isNotBlank() && call.info?.direction != CallDirection.Memo }?.let { names[it] ?: it }

/** First and last day of the period, both included; null for all time. */
fun Period.days(today: LocalDate): Pair<LocalDate, LocalDate>? {
    val month = YearMonth.from(today)
    return when (this) {
        Period.All -> null
        Period.Today -> today to today
        Period.Week -> today.minusDays(6) to today
        Period.Month -> today.minusDays(29) to today
        Period.ThisMonth -> month.atDay(1) to today
        Period.LastMonth -> month.minusMonths(1).let { it.atDay(1) to it.atEndOfMonth() }
        Period.ThreeMonths -> month.minusMonths(2).atDay(1) to today
        Period.ThisYear -> today.withDayOfYear(1) to today
        is Period.Months -> minOf(from, to).atDay(1) to maxOf(from, to).atEndOfMonth()
        is Period.Days -> minOf(from, to) to maxOf(from, to)
    }
}

/** Number of calls in each month, newest month first. */
fun monthCounts(calls: List<CallEntry>, zone: ZoneId): List<Pair<YearMonth, Int>> =
    calls.groupingBy { YearMonth.from(Instant.ofEpochMilli(it.startMs).atZone(zone)) }
        .eachCount()
        .toList()
        .sortedByDescending { it.first }

/**
 * Typed date, digits only: `ddmmyy` is a day, `mmyy` a whole month.
 * A month gives its first day for the start of a range and its last day for the end ([isEnd]).
 */
object DateInput {
    fun parse(digits: String, isEnd: Boolean): LocalDate? = runCatching {
        when (digits.length) {
            4 -> YearMonth.of(2000 + digits.substring(2, 4).toInt(), digits.substring(0, 2).toInt())
                .let { if (isEnd) it.atEndOfMonth() else it.atDay(1) }
            6 -> LocalDate.of(2000 + digits.substring(4, 6).toInt(), digits.substring(2, 4).toInt(), digits.substring(0, 2).toInt())
            else -> null
        }
    }.getOrNull()

    /** Dots between digit pairs: `010826` -> `01.08.26`, `0826` -> `08.26`. */
    fun format(digits: String): String = digits.chunked(2).joinToString(".")
}
