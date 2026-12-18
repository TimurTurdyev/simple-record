package dev.timurt.simplerecord.recording.service

import android.app.ForegroundServiceStartNotAllowedException
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import dev.timurt.simplerecord.App
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.recording.session.RecordingFailure
import dev.timurt.simplerecord.recording.session.RecordingState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import dev.timurt.simplerecord.core.text.displayName
import kotlinx.coroutines.launch

/** Keeps the process in the foreground while a session is not idle and shows its state. */
class RecordingService : LifecycleService() {
    private val container get() = (application as App).container
    private var watcher: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val notifications = container.notifications
        val session = container.session
        ServiceCompat.startForeground(this, RecordingNotifications.ID_STATUS, notifications.status(session.state.value), foregroundType())
        log.i { "foreground started type=${foregroundType()}" }
        if (watcher == null) watcher = lifecycleScope.launch { follow() }
        return START_NOT_STICKY
    }

    private suspend fun follow() {
        val notifications = container.notifications
        var lastFailure: RecordingFailure? = null
        var seenActive = false
        val files = LinkedHashSet<String>()
        var warnedSilent = false
        var warnedOneSide = false
        val silence = container.silence
        combine(container.session.state, silence.silent, silence.oneSide, ::Triple).collectLatest { (state, silent, oneSide) ->
            val muteKnown = container.callEvents.muted.value != null
            if (silent && state is RecordingState.Recording && !warnedSilent) {
                warnedSilent = true
                notifications.showSilentCapture()
            } else if (oneSide && !silent && state is RecordingState.Recording && !warnedOneSide) {
                warnedOneSide = true
                notifications.showOneSide(muteKnown)
            }
            when (state) {
                RecordingState.Idle -> {
                    // The session may not have started yet, or a very short call already ended.
                    if (!seenActive) delay(IDLE_GRACE_MS)
                    lastFailure?.let(notifications::showCallNotRecorded)
                        ?: if (files.size > 1) notifications.showRecordedInParts(files.size) else Unit
                    log.i { "session idle, leaving foreground" }
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                is RecordingState.Failed -> {
                    seenActive = true
                    lastFailure = state.failure
                    notifications.update(state)
                }
                is RecordingState.Recording -> {
                    seenActive = true
                    lastFailure = null
                    files += state.file.name
                    val number = state.call.number
                    val who = number?.let { displayName(it, container.contacts.names(listOf(it)), it) }
                    notifications.update(state, silent, who, oneSide, muteKnown)
                }
                else -> {
                    seenActive = true
                    notifications.update(state)
                }
            }
        }
    }

    override fun onDestroy() {
        log.i { "service destroyed" }
        super.onDestroy()
    }

    private fun foregroundType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC

    companion object {
        private val log = Logger("RecordingService")
        private const val IDLE_GRACE_MS = 5_000L

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, RecordingService::class.java))
            } catch (e: Exception) {
                val blocked = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is ForegroundServiceStartNotAllowedException
                log.e(e) { "cannot start foreground service (blocked=$blocked)" }
                (context.applicationContext as App).container.notifications.showServiceBlocked()
            }
        }
    }
}
