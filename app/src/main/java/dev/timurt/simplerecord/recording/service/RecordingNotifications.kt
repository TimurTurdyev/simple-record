package dev.timurt.simplerecord.recording.service

import dev.timurt.simplerecord.recording.marks.MarkReceiver
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dev.timurt.simplerecord.MainActivity
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.onboarding.SetupChecks
import dev.timurt.simplerecord.recording.session.RecordingFailure
import dev.timurt.simplerecord.recording.session.RecordingState

/** Every text here is derived from [RecordingState]; nothing claims recording on its own. */
class RecordingNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun ensureChannels() {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_STATUS, context.getString(R.string.channel_status), NotificationManager.IMPORTANCE_LOW),
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERTS, context.getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_DEFAULT),
        )
    }

    /**
     * [who] is the contact name or number of the call being recorded. [oneSide]: one side is not heard;
     * [muteKnown] says whether a muted microphone would have been noticed, which decides how sure the text is.
     */
    fun status(state: RecordingState, silent: Boolean = false, who: String? = null, oneSide: Boolean = false, muteKnown: Boolean = false): Notification {
        val builder = NotificationCompat.Builder(context, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_stat_record)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp())
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
        when (state) {
            is RecordingState.Recording -> builder
                .setContentTitle(
                    when {
                        silent -> context.getString(R.string.state_recording_silent)
                        oneSide -> context.getString(R.string.state_recording_one_side)
                        who != null -> context.getString(R.string.state_recording_who, who)
                        else -> context.getString(R.string.state_recording)
                    },
                )
                .setContentText(
                    when {
                        silent -> context.getString(R.string.state_recording_silent_text)
                        oneSide -> oneSideText(muteKnown)
                        else -> null
                    },
                )
                .setUsesChronometer(true)
                .setWhen(state.sinceMs)
                .setShowWhen(true)
                .addAction(0, context.getString(R.string.call_mark), MarkReceiver.intent(context))
            is RecordingState.Starting -> builder
                .setContentTitle(context.getString(R.string.state_starting))
                .setShowWhen(false)
            is RecordingState.Stopping -> builder
                .setContentTitle(context.getString(R.string.state_stopping))
                .setShowWhen(false)
            is RecordingState.Failed -> builder
                .setContentTitle(
                    context.getString(if (state.retryInMs != null) R.string.state_interrupted_retrying else R.string.state_not_recording),
                )
                .setContentText(describe(state.failure))
                .setShowWhen(false)
            RecordingState.Idle -> builder
                .setContentTitle(context.getString(R.string.state_idle))
                .setShowWhen(false)
        }
        return builder.build()
    }

    fun update(state: RecordingState, silent: Boolean = false, who: String? = null, oneSide: Boolean = false, muteKnown: Boolean = false) =
        manager.notify(ID_STATUS, status(state, silent, who, oneSide, muteKnown))

    /** Once per call: the status notification is low priority and easy to miss. */
    fun showSilentCapture() = alert(context.getString(R.string.alert_silent_title), context.getString(R.string.state_recording_silent_text))

    /** Once per call, like [showSilentCapture]. */
    fun showOneSide(muteKnown: Boolean) = alert(context.getString(R.string.alert_one_side_title), oneSideText(muteKnown))

    private fun oneSideText(muteKnown: Boolean) =
        context.getString(if (muteKnown) R.string.one_side_text else R.string.one_side_text_maybe_muted)

    fun showCallNotRecorded(failure: RecordingFailure) = alert(
        context.getString(R.string.alert_call_not_fully_recorded),
        describe(failure),
    )

    /** Shown after a reboot or an update until the background process can be started. */
    fun showShellNotReady() {
        val intent = SetupChecks.wirelessDebuggingIntent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val notification = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_record)
            .setContentTitle(context.getString(R.string.alert_shell_not_ready_title))
            .setContentText(context.getString(R.string.alert_shell_not_ready_text))
            .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(R.string.alert_shell_not_ready_text)))
            .setContentIntent(PendingIntent.getActivity(context, 1, intent, PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true)
            .build()
        manager.notify(ID_SHELL, notification)
    }

    fun hideShellNotReady() = manager.cancel(ID_SHELL)

    fun showRecordedInParts(count: Int) = alert(
        context.getString(R.string.alert_recorded_in_parts_title),
        context.resources.getQuantityString(R.plurals.alert_recorded_in_parts_text, count, count),
    )

    fun showMessengerNeedsAndroid14() = alert(
        context.getString(R.string.alert_messenger_needs_14_title),
        context.getString(R.string.alert_messenger_needs_14_text),
    )

    fun showDetectionFallback() = alert(
        context.getString(R.string.alert_detection_fallback_title),
        context.getString(R.string.alert_detection_fallback_text),
    )

    fun showDetectionNeedsSetup() = alert(
        context.getString(R.string.alert_detection_setup_title),
        context.getString(R.string.alert_detection_setup_text),
        Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_SETUP, true),
    )

    fun showServiceBlocked() = alert(
        context.getString(R.string.alert_service_blocked_title),
        context.getString(R.string.alert_service_blocked_text),
    )

    private fun alert(title: String, text: String, open: Intent? = null) {
        val notification = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_record)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open?.let { openApp(it) } ?: openApp())
            .setAutoCancel(true)
            .build()
        manager.notify(ID_ALERT, notification)
    }

    fun describe(failure: RecordingFailure): String = when (failure) {
        is RecordingFailure.ShellUnavailable -> context.getString(R.string.failure_shell, failure.reason)
        is RecordingFailure.Storage -> context.getString(R.string.failure_storage, failure.message)
        is RecordingFailure.CaptureEnded -> context.getString(R.string.failure_capture_ended, failure.reason)
        is RecordingFailure.CaptureError -> context.getString(R.string.failure_capture_error, failure.message)
        is RecordingFailure.WriteError -> context.getString(R.string.failure_write, failure.message)
        RecordingFailure.StartTimeout -> context.getString(R.string.failure_start_timeout)
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun openApp(intent: Intent): PendingIntent = PendingIntent.getActivity(
        context, REQUEST_SETUP,
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        const val ID_STATUS = 1
        const val ID_ALERT = 2
        const val ID_SHELL = 3
        private const val REQUEST_SETUP = 2
        private const val CHANNEL_STATUS = "recording_status"
        private const val CHANNEL_ALERTS = "recording_alerts"
    }
}
