package dev.timurt.simplerecord.transcription.run

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import dev.timurt.simplerecord.MainActivity
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.core.logging.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Runs the queue in the foreground for a transcript requested from a screen. Lives in the `:asr` process. */
class TranscriptionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var stopping = false
    private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            log.i { "stop requested" }
            stopping = true
            return START_NOT_STICKY
        }
        AsrProcess.notifications(this).ensureChannel()
        val notification = AsrProcess.notifications(this).progress(null, 0f)
        val type = if (Build.VERSION.SDK_INT >= 35) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        }
        startForeground(AsrNotifications.ID, notification, type)
        // A new request after "Stop" keeps the current run going instead of being lost with it.
        stopping = false
        if (running) return START_NOT_STICKY
        running = true
        scope.launch {
            try {
                AsrProcess.runner(this@TranscriptionService).run(wait = true, background = false, shouldStop = { stopping }) { _, index, fraction ->
                    AsrProcess.notifications(this@TranscriptionService).update(index, fraction)
                }
            } finally {
                running = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        log.w { "foreground time limit reached" }
        stopping = true
    }

    override fun onDestroy() {
        stopping = true
        scope.cancel()
    }

    companion object {
        private val log = Logger("TranscriptionService")
        private const val ACTION_STOP = "stop"

        fun start(context: Context) {
            context.startForegroundService(Intent(context, TranscriptionService::class.java))
        }

        fun stopIntent(context: Context): PendingIntent = PendingIntent.getService(
            context, 1, Intent(context, TranscriptionService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

class AsrNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun ensureChannel() {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.channel_transcription), NotificationManager.IMPORTANCE_LOW),
        )
    }

    fun progress(index: Int?, fraction: Float): Notification {
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
        )
        val text = if (index == null) {
            context.getString(R.string.transcription_preparing)
        } else {
            context.getString(R.string.transcription_progress, index + 1, (fraction * 100).toInt())
        }
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_record)
            .setContentTitle(context.getString(R.string.transcription_title))
            .setContentText(text)
            .setProgress(100, (fraction * 100).toInt(), index == null)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, context.getString(R.string.transcription_stop), TranscriptionService.stopIntent(context))
            .build()
    }

    fun update(index: Int, fraction: Float) {
        manager.notify(ID, progress(index, fraction))
    }

    companion object {
        const val ID = 3001
        private const val CHANNEL = "transcription"
    }
}
