package dev.timurt.simplerecord.core.adb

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
import androidx.core.app.RemoteInput
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.timurt.simplerecord.App
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.core.logging.Logger
import io.github.muntashirakon.adb.android.AdbMdns
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Lives while the user is in the wireless debugging screen: finds the pairing port over mDNS
 * and takes the pairing code from a notification, because leaving Settings closes the code dialog.
 */
class PairingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var mdns: AdbMdns? = null
    @Volatile private var port = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CODE -> onCode(intent)
            ACTION_STOP -> stopSelf()
            else -> begin()
        }
        return START_NOT_STICKY
    }

    private fun begin() {
        ensureChannel()
        ServiceCompat.startForeground(this, NOTIFICATION_ID, waitingNotification(), foregroundType())
        if (mdns?.isRunning == true) return
        mdns = AdbMdns(this, AdbMdns.SERVICE_TYPE_TLS_PAIRING) { _, found ->
            if (found > 0 && found != port) {
                port = found
                log.i { "pairing service found on port $found" }
                notify(codeNotification())
            }
        }.also { it.start() }
        scope.launch {
            delay(TIMEOUT_MS)
            log.w { "pairing timed out" }
            stopSelf()
        }
        log.i { "waiting for the pairing dialog" }
    }

    private fun onCode(intent: Intent) {
        val code = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_CODE)?.toString()?.filter(Char::isDigit)
        if (code.isNullOrEmpty() || port == 0) {
            log.w { "code or port missing (port=$port)" }
            return
        }
        notify(progressNotification())
        val adb = (application as App).container.wirelessAdb
        scope.launch {
            val ok = runCatching { adb.pair(port, code) }
                .onFailure { log.e(it) { "pairing failed" } }
                .isSuccess
            notify(resultNotification(ok))
            delay(if (ok) 3_000 else 10_000)
            stopSelf()
        }
    }

    override fun onDestroy() {
        mdns?.stop()
        scope.cancel()
        super.onDestroy()
    }

    private fun ensureChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_pairing), NotificationManager.IMPORTANCE_HIGH),
        )
    }

    private fun base() = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_stat_record)
        .setOnlyAlertOnce(true)
        .addAction(0, getString(R.string.action_cancel), servicePendingIntent(ACTION_STOP, 1, mutable = false))

    private fun waitingNotification() = base()
        .setContentTitle(getString(R.string.pairing_waiting_title))
        .setContentText(getString(R.string.pairing_waiting_text))
        .setStyle(NotificationCompat.BigTextStyle().bigText(getString(R.string.pairing_waiting_text)))
        .build()

    private fun codeNotification(): android.app.Notification {
        val input = RemoteInput.Builder(KEY_CODE).setLabel(getString(R.string.pairing_code_label)).build()
        val action = NotificationCompat.Action.Builder(0, getString(R.string.pairing_enter_code), servicePendingIntent(ACTION_CODE, 2, mutable = true))
            .addRemoteInput(input)
            .build()
        return base()
            .setContentTitle(getString(R.string.pairing_found_title))
            .setContentText(getString(R.string.pairing_found_text))
            .addAction(action)
            .build()
    }

    private fun progressNotification() = base().setContentTitle(getString(R.string.pairing_in_progress)).setProgress(0, 0, true).build()

    private fun resultNotification(ok: Boolean) = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_stat_record)
        .setContentTitle(getString(if (ok) R.string.pairing_done else R.string.pairing_failed))
        .build()

    private fun notify(notification: android.app.Notification) =
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)

    private fun servicePendingIntent(action: String, requestCode: Int, mutable: Boolean): PendingIntent =
        PendingIntent.getService(
            this, requestCode, Intent(this, PairingService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE,
        )

    private fun foregroundType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0

    companion object {
        private val log = Logger("Pairing")
        private const val CHANNEL = "adb_pairing"
        private const val NOTIFICATION_ID = 10
        private const val KEY_CODE = "code"
        private const val ACTION_CODE = "dev.timurt.simplerecord.PAIRING_CODE"
        private const val ACTION_STOP = "dev.timurt.simplerecord.PAIRING_STOP"
        private const val TIMEOUT_MS = 5 * 60_000L

        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, PairingService::class.java))
    }
}
