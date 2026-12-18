package dev.timurt.simplerecord.library.imports

import dev.timurt.simplerecord.detection.CallDirection
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** What a recording's file name tells about its call; any field may be missing. */
data class ForeignCall(
    val startedAtMs: Long? = null,
    val number: String? = null,
    val name: String? = null,
    val direction: CallDirection? = null,
)

/**
 * Reads the file names of other call recorders. BCR and Honor/Huawei are known formats; Samsung and Xiaomi are
 * taken from reports and not checked on files, which is why the call log match decides in the end.
 */
object ForeignName {
    private val BCR = Regex("""^(\d{8}_\d{6})\.(\d{3})([+-]\d{4})(?:_(in|out|conference))?(?:_sim\d+)?(?:_(\+?\d{3,15}))?(?:_(.+))?$""")
    private val HONOR = Regex("""^(?:(.+)@)?(\+?\d{3,15})_(\d{14})$""")
    private val XIAOMI = Regex("""^(.*)\((\+?[\d ]{3,20})\)_(\d{14})$""")
    private val SAMSUNG = Regex("""^Call recording (.+)_(\d{6})_(\d{6})$""", RegexOption.IGNORE_CASE)
    private val STAMP_14 = Regex("""(?<!\d)(20\d{12})(?!\d)""")
    private val STAMP_SPLIT = Regex("""(?<!\d)(20\d{2})[-_.]?(\d{2})[-_.]?(\d{2})[ _T-]+(\d{2})[-_.:]?(\d{2})[-_.:]?(\d{2})(?!\d)""")
    private val NUMBER = Regex("""(?<![\d])\+?\d{6,15}(?![\d])""")

    fun parse(fileName: String, zone: TimeZone = TimeZone.getDefault()): ForeignCall {
        val base = fileName.substringBeforeLast('.').trim()
        return bcr(base) ?: xiaomi(base, zone) ?: honor(base, zone) ?: samsung(base, zone) ?: generic(base, zone)
    }

    private fun bcr(base: String): ForeignCall? {
        val m = BCR.matchEntire(base) ?: return null
        val (stamp, millis, offset, direction, number, name) = m.destructured
        val time = time("yyyyMMdd_HHmmssZ", stamp + offset, TimeZone.getTimeZone("UTC")) ?: return null
        return ForeignCall(
            startedAtMs = time + millis.toLong(),
            number = number.ifEmpty { null },
            name = name.replace('_', ' ').trim().ifEmpty { null },
            direction = when (direction) {
                "in" -> CallDirection.Incoming
                "out" -> CallDirection.Outgoing
                else -> null
            },
        )
    }

    private fun honor(base: String, zone: TimeZone): ForeignCall? {
        val m = HONOR.matchEntire(base) ?: return null
        val (name, number, stamp) = m.destructured
        val time = time("yyyyMMddHHmmss", stamp, zone) ?: return null
        return ForeignCall(time, number, name.trim().ifEmpty { null })
    }

    private fun xiaomi(base: String, zone: TimeZone): ForeignCall? {
        val m = XIAOMI.matchEntire(base) ?: return null
        val (name, number, stamp) = m.destructured
        val time = time("yyyyMMddHHmmss", stamp, zone) ?: return null
        return ForeignCall(time, number.replace(" ", ""), name.trim().ifEmpty { null })
    }

    private fun samsung(base: String, zone: TimeZone): ForeignCall? {
        val m = SAMSUNG.matchEntire(base) ?: return null
        val (who, date, clock) = m.destructured
        val time = time("yyMMddHHmmss", date + clock, zone) ?: return null
        val digits = who.filter { it.isDigit() }
        val isNumber = digits.length >= 3 && who.all { it.isDigit() || it in "+ -()" }
        return ForeignCall(time, if (isNumber) who.filter { it.isDigit() || it == '+' } else null, if (isNumber) null else who.trim())
    }

    /** A date and time somewhere in the name, and a number next to it if there is one. */
    private fun generic(base: String, zone: TimeZone): ForeignCall {
        var rest = base
        val time = STAMP_14.find(base)?.let { m ->
            time("yyyyMMddHHmmss", m.groupValues[1], zone)?.also { rest = base.removeRange(m.range) }
        } ?: STAMP_SPLIT.find(base)?.let { m ->
            val (y, mo, d, h, mi, s) = m.destructured
            time("yyyyMMddHHmmss", y + mo + d + h + mi + s, zone)?.also { rest = base.removeRange(m.range) }
        }
        return ForeignCall(time, NUMBER.findAll(rest).map { it.value }.firstOrNull { !isDate(it, zone) })
    }

    // AUD_20231010_0001: eight digits that make a date are no phone number.
    private fun isDate(digits: String, zone: TimeZone) = digits.length == 8 && time("yyyyMMdd", digits, zone) != null

    private fun time(pattern: String, text: String, zone: TimeZone): Long? {
        val format = SimpleDateFormat(pattern, Locale.US).apply {
            isLenient = false
            timeZone = zone
        }
        val position = ParsePosition(0)
        val date = format.parse(text, position) ?: return null
        if (position.index != text.length) return null
        return date.time.takeIf { it in MIN_MS..MAX_MS }
    }

    // 2000-01-01 .. 2100-01-01: anything outside is a number that looked like a date.
    private const val MIN_MS = 946_684_800_000L
    private const val MAX_MS = 4_102_444_800_000L
}
