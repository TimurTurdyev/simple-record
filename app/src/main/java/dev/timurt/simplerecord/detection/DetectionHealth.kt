package dev.timurt.simplerecord.detection

import dev.timurt.simplerecord.core.logging.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Some firmwares (Vivo, iQOO, at times Xiaomi) take manage_ongoing_calls back, and Telecom silently stops binding
 * the InCallService. Checked whenever the shell process attaches: grant again once, else fall back to PHONE_STATE.
 */
class DetectionHealth(
    private val access: OngoingCallsAccess,
    private val components: DetectionComponents,
    private val phonePermissions: () -> Boolean,
    /** The chosen mode, or null while the first-run setup is not done: the wizard asks for access itself. */
    private val mode: suspend () -> DetectionMode?,
    private val setMode: suspend (DetectionMode) -> Unit,
    private val notify: (Outcome) -> Unit,
) {
    enum class Outcome { FellBack, NeedsSetup }

    private val mutex = Mutex()
    private var setupNoticeShown = false

    suspend fun check(reason: String) = mutex.withLock {
        if (mode() != DetectionMode.InCall || !components.supported(DetectionMode.InCall)) return@withLock
        if (access.isGranted()) {
            log.d { "ongoing calls access in place ($reason)" }
            return@withLock
        }
        log.w { "ongoing calls access is gone ($reason), granting again" }
        // The fallback stays until the user changes it: one failure right after the shell attached is not enough.
        val granted = grant() || run {
            delay(RETRY_MS)
            grant()
        }
        if (granted) {
            log.i { "ongoing calls access restored" }
            return@withLock
        }
        if (phonePermissions()) {
            setMode(DetectionMode.PhoneState)
            log.w { "switched to PHONE_STATE detection" }
            notify(Outcome.FellBack)
        } else {
            log.w { "no access to calls and no phone permissions: calls go unnoticed" }
            // The shell attaches after every app restart; once per process is reminder enough.
            if (!setupNoticeShown) notify(Outcome.NeedsSetup)
            setupNoticeShown = true
        }
    }

    private suspend fun grant(): Boolean = try {
        access.grant()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.w(e) { "grant failed" }
        false
    }

    private companion object {
        val log = Logger("DetectionHealth")
        const val RETRY_MS = 3_000L
    }
}
