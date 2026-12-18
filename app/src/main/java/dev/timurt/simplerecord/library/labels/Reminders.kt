package dev.timurt.simplerecord.library.labels

import android.content.Intent
import android.provider.CalendarContract
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Opens the calendar's own "new event" screen; nothing is saved without the user. */
object Reminders {
    private const val EVENT_MS = 30 * 60 * 1000L

    fun intent(deadline: Deadline, title: String): Intent {
        val begin = deadline.at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        return Intent(Intent.ACTION_INSERT)
            .setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, title)
            .putExtra(CalendarContract.Events.DESCRIPTION, deadline.phrase)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, begin + EVENT_MS)
            .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, deadline.time == null)
    }

    fun format(deadline: Deadline, locale: Locale): String {
        val day = deadline.date.format(DateTimeFormatter.ofPattern("EEE, d MMM", locale))
        return deadline.time?.let { "$day, ${it.format(DateTimeFormatter.ofPattern("HH:mm"))}" } ?: day
    }
}
