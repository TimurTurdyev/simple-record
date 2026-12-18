package dev.timurt.simplerecord.tasks

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dev.timurt.simplerecord.App
import dev.timurt.simplerecord.MainActivity
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.core.model.Task
import dev.timurt.simplerecord.settings.data.SettingsRepository
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZonedDateTime

/**
 * One notification a day with what is due: today's tasks and how many are overdue; none when there is nothing. Set
 * for the next hour the settings name with an inexact alarm, so it may come a few minutes late; set again after each.
 */
class TaskDigest(private val context: Context, private val settings: SettingsRepository, private val tasks: TaskBook) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val alarms = context.getSystemService(AlarmManager::class.java)

    fun ensureChannel() {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.channel_tasks), NotificationManager.IMPORTANCE_DEFAULT).apply {
                setSound(null, null)
                enableVibration(false)
            },
        )
    }

    /** Sets the next alarm as the settings say, or clears it. */
    suspend fun schedule() {
        val s = settings.current()
        val intent = PendingIntent.getBroadcast(context, 0, Intent(context, Receiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (!s.taskDigest) {
            alarms.cancel(intent)
            return
        }
        val now = ZonedDateTime.now()
        var at = now.withHour(s.taskDigestHour).withMinute(0).withSecond(0).withNano(0)
        if (!at.isAfter(now)) at = at.plusDays(1)
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toInstant().toEpochMilli(), intent)
    }

    /** Shows what is due today, then sets the next alarm. */
    suspend fun fire() {
        runCatching { tasks.refresh() }.onFailure { log.w(it) { "tasks not refreshed for the digest" } }
        val today = LocalDate.now()
        val open = tasks.tasks.value.filter { it.state == Task.State.Accepted && !it.done && it.dir != Task.Dir.Theirs }
        val due = open.filter { it.dueDate == today }
        val overdue = open.count { it.dueDate != null && it.dueDate < today }
        if (due.isNotEmpty() || overdue > 0) {
            val lines = due.map { it.what.replaceFirstChar(Char::uppercaseChar) } +
                listOfNotNull(overdue.takeIf { it > 0 }?.let { context.resources.getQuantityString(R.plurals.digest_overdue, it, it) })
            val open = PendingIntent.getActivity(
                context, 0,
                Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_TASKS, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val body = lines.joinToString("\n")
            manager.notify(
                ID,
                NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_stat_record)
                    .setContentTitle(context.getString(R.string.digest_title))
                    .setContentText(body)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build(),
            )
            log.i { "task digest: ${due.size} due, $overdue overdue" }
        }
        schedule()
    }

    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val container = (context.applicationContext as App).container
            val pending = goAsync()
            container.appScope.launch {
                try {
                    container.taskDigest.fire()
                } finally {
                    pending.finish()
                }
            }
        }
    }

    private companion object {
        val log = Logger("TaskDigest")
        const val CHANNEL = "tasks"
        const val ID = 3001
    }
}
