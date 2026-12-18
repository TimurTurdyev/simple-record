package dev.timurt.simplerecord.library.notify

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
import dev.timurt.simplerecord.core.model.Topic
import dev.timurt.simplerecord.library.labels.Deadline
import dev.timurt.simplerecord.library.labels.Reminders
import dev.timurt.simplerecord.ui.formatDuration
import kotlinx.coroutines.launch

/** The card a finished call leaves in the shade; filled in with the transcript once it is ready. */
class CallCard(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    /** [key] is the file name of the call's first part, as used by transcripts; [topic] is offered for the call. */
    data class Shown(val key: String, val title: String, val callMs: Long, val topic: Topic? = null, val shownMs: Long = System.currentTimeMillis())

    @Volatile var current: Shown? = null
        private set

    fun ensureChannel() {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.channel_after_call), NotificationManager.IMPORTANCE_DEFAULT).apply {
                setSound(null, null)
                enableVibration(false)
            },
        )
    }

    /** [suggestions] is how many tasks the Mac found in the call, offered for sorting right from the card. */
    fun show(card: Shown, text: String? = null, spam: Boolean = false, deadline: Deadline? = null, suggestions: Int = 0) {
        current = card
        val due = deadline?.let { context.getString(R.string.card_deadline, Reminders.format(it, context.resources.configuration.locales[0])) }
        val found = suggestions.takeIf { it > 0 }?.let { context.getString(R.string.card_tasks, it) }
        val body = listOfNotNull(due, found, text ?: context.getString(R.string.card_transcribing)).joinToString("\n")
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_record)
            .setContentTitle(context.getString(R.string.card_title, card.title, formatDuration(card.callMs)))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(open(card.key))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
        val remind = if (deadline != null && !spam) {
            PendingIntent.getActivity(
                context, (card.key + "remind").hashCode(),
                Reminders.intent(deadline, context.getString(R.string.reminder_title, card.title)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        } else null
        // Only three buttons fit, the most useful first; someone on a topic is no spammer, so spam goes last.
        val actions = listOfNotNull(
            context.getString(R.string.action_play) to open(card.key),
            card.topic?.let { context.getString(R.string.card_to_topic, it.name) to toTopic(card.key, it.id) },
            found?.let { context.getString(R.string.action_triage) to triage(card.key) },
            remind?.let { context.getString(R.string.action_remind) to it },
            context.getString(R.string.action_star) to action(card.key, ACTION_STAR),
            if (!spam && card.topic == null) context.getString(R.string.action_mark_spam) to action(card.key, ACTION_SPAM) else null,
        )
        actions.take(MAX_ACTIONS).forEach { (label, intent) -> builder.addAction(0, label, intent) }
        manager.notify(ID, builder.build())
    }

    fun dismiss() {
        manager.cancel(ID)
        current = null
    }

    private fun open(key: String): PendingIntent = PendingIntent.getActivity(
        context, key.hashCode(),
        Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_CALL, key).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun action(key: String, action: String): PendingIntent = PendingIntent.getBroadcast(
        context, (key + action).hashCode(),
        Intent(context, Actions::class.java).setAction(action).putExtra(EXTRA_KEY, key),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun triage(key: String): PendingIntent = PendingIntent.getActivity(
        context, (key + "triage").hashCode(),
        Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_TRIAGE, key).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun toTopic(key: String, topic: String): PendingIntent = PendingIntent.getBroadcast(
        context, (key + ACTION_TOPIC).hashCode(),
        Intent(context, Actions::class.java).setAction(ACTION_TOPIC).putExtra(EXTRA_KEY, key).putExtra(EXTRA_TOPIC, topic),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    class Actions : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val key = intent.getStringExtra(EXTRA_KEY) ?: return
            val container = (context.applicationContext as App).container
            val pending = goAsync()
            container.appScope.launch {
                try {
                    when (intent.action) {
                        ACTION_STAR -> container.transcriptions.setStarred(key, true)
                        ACTION_SPAM -> container.transcriptions.setSpam(key, true)
                        ACTION_TOPIC -> intent.getStringExtra(EXTRA_TOPIC)?.let { topic ->
                            container.topicBook.setRecordTopic(key, topic)
                            container.macSync.syncSoon()
                        }
                    }
                    log.i { "card action ${intent.action}" }
                    container.callCard.dismiss()
                } finally {
                    pending.finish()
                }
            }
        }
    }

    companion object {
        private val log = Logger("CallCard")
        private const val CHANNEL = "after_call"
        private const val ID = 2001
        private const val EXTRA_KEY = "key"
        private const val ACTION_STAR = "dev.timurt.simplerecord.CARD_STAR"
        private const val ACTION_SPAM = "dev.timurt.simplerecord.CARD_SPAM"
        private const val ACTION_TOPIC = "dev.timurt.simplerecord.CARD_TOPIC"
        private const val EXTRA_TOPIC = "topic"
        private const val MAX_ACTIONS = 3
    }
}
