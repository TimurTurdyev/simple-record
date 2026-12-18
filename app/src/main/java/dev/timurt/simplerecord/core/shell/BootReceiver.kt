package dev.timurt.simplerecord.core.shell

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.timurt.simplerecord.App
import dev.timurt.simplerecord.core.logging.Logger
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Starts the app after a reboot or an update, when nothing else would; App.onCreate brings the shell up, this only tells the user when it could not. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val container = (context.applicationContext as App).container
        val pending = goAsync()
        container.appScope.launch {
            try {
                // Alarms do not survive a reboot.
                container.taskDigest.schedule()
                delay(CHECK_DELAY_MS)
                val running = container.shell.status.value == ShellStatus.Running
                log.i { "${intent.action?.substringAfterLast('.')} check: shell running=$running" }
                if (!running) container.notifications.showShellNotReady()
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        val log = Logger("Boot")
        const val CHECK_DELAY_MS = 5_000L
    }
}
