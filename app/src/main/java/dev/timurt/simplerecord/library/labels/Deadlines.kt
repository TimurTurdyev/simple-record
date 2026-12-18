package dev.timurt.simplerecord.library.labels

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

/**
 * A phrase from the call that names a moment, and that moment; [time] is null when only the day is known.
 * [line] is the index of the line the phrase starts in, when it came from [Deadlines.find].
 */
data class Deadline(val phrase: String, val date: LocalDate, val time: LocalTime?, val line: Int = -1) {
    val at: LocalDateTime get() = date.atTime(time ?: LocalTime.of(9, 0))
}

/**
 * Finds days and times people agree on in a call: "завтра", "в пятницу в шесть вечера", "до восьми",
 * "через три дня", "15 ноября", "к 18:30". Only phrases with a day or an hour count; "сейчас" and
 * "потом" do not.
 */
object Deadlines {
    /**
     * In a dialog one arrangement often spans lines: "давай завтра" from one side, "в девять утра" next.
     * A line with only a day is read together with a following line that has only an hour; a day said again
     * with its hour is one arrangement, not two.
     */
    fun find(lines: List<String>, now: LocalDateTime): List<Deadline> {
        val found = ArrayList<Deadline>()
        var i = 0
        while (i < lines.size) {
            val line = tokens(lines[i])
            // "Сегодня сделаешь или завтра?" - the answer in the next lines picks the day, not the question.
            if ("или" in line && dayWords(line) > 1) {
                val answer = (i + 1..minOf(i + ANSWER_LINES, lines.lastIndex)).firstOrNull { dayWords(tokens(lines[it])) == 1 }
                if (answer != null) {
                    parse(lines[answer], now)?.let { found += it.copy(phrase = lines[i].trim() + " " + lines[answer].trim(), line = i) }
                    i = answer + 1
                } else {
                    i++
                }
                continue
            }
            val next = lines.getOrNull(i + 1)?.let(::tokens)
            if (next != null && day(line, now) != null && time(line) == null && day(next, now) == null && time(next) != null) {
                parse(lines[i].trim() + " " + lines[i + 1].trim(), now)?.let { found += it.copy(line = i) }
                i += 2
                continue
            }
            parse(lines[i], now)?.let { found += it.copy(line = i) }
            i++
        }
        return found
            .filterNot { d -> d.time == null && found.any { it.time != null && it.date == d.date } }
            .distinctBy { it.date to it.time }
    }

    fun parse(line: String, now: LocalDateTime): Deadline? {
        val words = tokens(line)
        if (words.isEmpty()) return null
        val day = day(words, now)
        val time = time(words)
        if (day == null && time == null) return null
        // What already happened is no deadline: "вчера", or an hour of the same day that has passed.
        if ("вчера" in words || "позавчера" in words) return null
        if (day == now.toLocalDate() && time != null && time.isBefore(now.toLocalTime())) return null
        // A question with "сегодня" alone is small talk ("до скольки вы сегодня работаете?"), not a date to remember.
        if (time == null && "сегодня" in words && line.trimEnd().endsWith("?")) return null
        val date = day ?: if (time!!.isAfter(now.toLocalTime())) now.toLocalDate() else now.toLocalDate().plusDays(1)
        return Deadline(line.trim(), date, time)
    }

    private fun tokens(line: String): List<String> =
        line.lowercase().replace('ё', 'е').split(Regex("[^\\p{L}\\p{N}:]+")).filter { it.isNotEmpty() }

    private val weekdays = mapOf(
        "понедельник" to DayOfWeek.MONDAY, "вторник" to DayOfWeek.TUESDAY, "среду" to DayOfWeek.WEDNESDAY,
        "среда" to DayOfWeek.WEDNESDAY, "четверг" to DayOfWeek.THURSDAY, "пятницу" to DayOfWeek.FRIDAY,
        "пятница" to DayOfWeek.FRIDAY, "субботу" to DayOfWeek.SATURDAY, "суббота" to DayOfWeek.SATURDAY,
        "воскресенье" to DayOfWeek.SUNDAY,
    )
    private val months = listOf(
        "января", "февраля", "марта", "апреля", "мая", "июня",
        "июля", "августа", "сентября", "октября", "ноября", "декабря",
    )
    private val numbers = mapOf(
        "один" to 1, "одного" to 1, "час" to 1, "два" to 2, "двух" to 2, "три" to 3, "трех" to 3, "четыре" to 4,
        "четырех" to 4, "пять" to 5, "пяти" to 5, "шесть" to 6, "шести" to 6, "семь" to 7, "семи" to 7,
        "восемь" to 8, "восьми" to 8, "девять" to 9, "девяти" to 9, "десять" to 10, "десяти" to 10,
        "одиннадцать" to 11, "одиннадцати" to 11, "двенадцать" to 12, "двенадцати" to 12,
    )
    private val timePrepositions = setOf("в", "к", "до", "около", "после", "часов", "часам")

    private const val DAY_STARTS_AT = 5
    // How far below a question its answer is looked for.
    private const val ANSWER_LINES = 2
    private val DAY_WORDS = setOf("сегодня", "завтра", "послезавтра")

    private fun dayWords(w: List<String>): Int = w.count { it in DAY_WORDS }

    private fun number(word: String): Int? = word.toIntOrNull() ?: numbers[word]

    private fun day(w: List<String>, now: LocalDateTime): LocalDate? {
        val today = now.toLocalDate()
        // Before dawn people still live in the evening's day: at one at night "завтра" is the coming morning.
        val base = if (now.hour < DAY_STARTS_AT) today.minusDays(1) else today
        // "завтра-послезавтра" means by tomorrow at the latest.
        if ("завтра" in w) return base.plusDays(1)
        if ("послезавтра" in w) return base.plusDays(2)
        if ("сегодня" in w) return today
        w.forEachIndexed { i, word ->
            weekdays[word]?.let { return base.with(TemporalAdjusters.next(it)) }
            if (word == "через") {
                val n = w.getOrNull(i + 1)
                val unit = w.getOrNull(i + 2)
                when {
                    n == "неделю" -> return base.plusWeeks(1)
                    unit == "день" || unit?.startsWith("дн") == true -> number(n ?: "")?.let { return base.plusDays(it.toLong()) }
                }
            }
            val month = months.indexOf(word)
            if (month >= 0) {
                val dayOfMonth = w.getOrNull(i - 1)?.toIntOrNull() ?: return@forEachIndexed
                val candidate = runCatching { LocalDate.of(today.year, month + 1, dayOfMonth) }.getOrNull() ?: return@forEachIndexed
                return if (candidate.isBefore(today)) candidate.plusYears(1) else candidate
            }
            if (word == "числа") {
                val dayOfMonth = w.getOrNull(i - 1)?.toIntOrNull() ?: return@forEachIndexed
                val candidate = runCatching { today.withDayOfMonth(dayOfMonth) }.getOrNull() ?: return@forEachIndexed
                return if (candidate.isBefore(today)) candidate.plusMonths(1) else candidate
            }
        }
        return null
    }

    private fun time(w: List<String>): LocalTime? {
        w.forEachIndexed { i, word ->
            Regex("^(\\d{1,2}):(\\d{2})$").find(word)?.let { m ->
                val h = m.groupValues[1].toInt()
                val min = m.groupValues[2].toInt()
                if (h < 24 && min < 60) return LocalTime.of(h, min)
            }
            if (word !in timePrepositions) return@forEachIndexed
            val hour = number(w.getOrNull(i + 1) ?: return@forEachIndexed) ?: return@forEachIndexed
            if (hour !in 1..23) return@forEachIndexed
            // "до 15 ноября", "к 5 числа" name a day.
            val after = w.getOrNull(i + 2)
            if (after == "числа" || after in months) return@forEachIndexed
            // "в 6 часов", "в шесть вечера"; a bare number after "в" also catches "в 2 кабинет", so it needs a hint.
            val next = w.getOrNull(i + 2)
            val minutes = next?.toIntOrNull()?.takeIf { it in 0..59 && hour <= 23 }
            val part = w.drop(i + 2).take(2)
            val evening = "вечера" in part || ("дня" in part && hour <= 6)
            val morning = "утра" in part
            val hinted = evening || morning || "часов" in part || "часа" in part || minutes != null || word != "в" || w.getOrNull(i + 1) in numbers
            if (!hinted) return@forEachIndexed
            var h = hour
            if (evening && h < 12) h += 12
            // A call about the afternoon usually means "в шесть" = 18:00, not 6 in the morning.
            if (!evening && !morning && h in 1..7) h += 12
            return LocalTime.of(h % 24, minutes ?: 0)
        }
        return null
    }
}
