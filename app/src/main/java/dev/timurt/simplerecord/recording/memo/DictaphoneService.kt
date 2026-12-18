package dev.timurt.simplerecord.recording.memo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import dev.timurt.simplerecord.App
import dev.timurt.simplerecord.MainActivity
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.recording.session.RecordingState
import dev.timurt.simplerecord.ui.formatDuration
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Keeps the app in the foreground with the microphone while a note is recorded; shows time and controls. */
class DictaphoneService : LifecycleService() {
    private val dictaphone get() = (application as App).container.dictaphone
    private var started = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_PAUSE -> dictaphone.togglePause()
            ACTION_STOP -> lifecycleScope.launch { dictaphone.stop() }
            ACTION_MARK -> dictaphone.mark()
        }
        if (!started) {
            started = true
            ensureChannel()
            ServiceCompat.startForeground(this, ID, build(0, paused = false), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            lifecycleScope.launch {
                combine(dictaphone.session.state, dictaphone.mic.recordedMs, dictaphone.mic.paused, ::Triple).collect { (state, ms, paused) ->
                    if (state is RecordingState.Idle) {
                        log.i { "note idle, leaving foreground" }
                        ServiceCompat.stopForeground(this@DictaphoneService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else {
                        getSystemService(NotificationManager::class.java).notify(ID, build(ms, paused))
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun build(ms: Long, paused: Boolean): Notification {
        val task = dictaphone.task.value
        val target = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (task != null) target.putExtra(MainActivity.EXTRA_OPEN_NOTE, task) else target.putExtra(MainActivity.EXTRA_OPEN_DICTAPHONE, true)
        val open = PendingIntent.getActivity(this, 0, target, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_record)
            .setContentTitle(getString(if (paused) R.string.dictaphone_paused else R.string.dictaphone_recording))
            .setContentText(formatDuration(ms))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, getString(R.string.dictaphone_mark), action(ACTION_MARK))
            .addAction(0, getString(if (paused) R.string.dictaphone_resume else R.string.dictaphone_pause), action(ACTION_PAUSE))
            .addAction(0, getString(R.string.dictaphone_stop), action(ACTION_STOP))
            .build()
    }

    private fun action(name: String): PendingIntent =
        PendingIntent.getService(this, name.hashCode(), Intent(this, DictaphoneService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE)

    private fun ensureChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.dictaphone_channel), NotificationManager.IMPORTANCE_LOW),
        )
    }

    companion object {
        private val log = Logger("DictaphoneService")
        private const val CHANNEL = "dictaphone"
        private const val ID = 4101
        private const val ACTION_PAUSE = "pause"
        private const val ACTION_STOP = "stop"
        private const val ACTION_MARK = "mark"

        /** Call from a visible screen: a microphone service may only start while the app is in use. */
        fun start(context: Context) {
            context.startForegroundService(Intent(context, DictaphoneService::class.java))
        }
    }
}
