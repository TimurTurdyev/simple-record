package dev.timurt.simplerecord.detection.phonestate

import android.telephony.TelephonyManager
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.core.logging.maskNumber
import dev.timurt.simplerecord.detection.CallActivityTracker
import dev.timurt.simplerecord.detection.CallDirection
import dev.timurt.simplerecord.detection.CallInfo
import dev.timurt.simplerecord.detection.CallPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * PHONE_STATE arrives twice per change, first without the number. OFFHOOK waits briefly
 * for the numbered copy so the file name gets the number. All calls look like one call here.
 */
class PhoneStateTracker(
    private val tracker: CallActivityTracker,
    private val mainScope: CoroutineScope,
) {
    private var ringing = false
    private var number: String? = null
    private var pendingStart: Job? = null
    private var startedAt = 0L

    fun onState(state: String, incomingNumber: String?) {
        if (!incomingNumber.isNullOrBlank()) number = incomingNumber
        log.d { "state=$state number=${maskNumber(incomingNumber)}" }
        when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                ringing = true
                startedAt = System.currentTimeMillis()
            }
            TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                if (tracker.has(CALL_ID) || pendingStart?.isActive == true) return
                if (startedAt == 0L) startedAt = System.currentTimeMillis()
                pendingStart = mainScope.launch {
                    delay(NUMBER_WAIT_MS)
                    val direction = if (ringing) CallDirection.Incoming else CallDirection.Outgoing
                    tracker.update(CALL_ID, CallInfo(number, direction, startedAt), CallPhase.Active)
                }
            }
            TelephonyManager.EXTRA_STATE_IDLE -> {
                pendingStart?.cancel()
                pendingStart = null
                tracker.update(CALL_ID, CallInfo(number, CallDirection.Unknown, startedAt), CallPhase.Ended)
                ringing = false
                number = null
                startedAt = 0L
            }
        }
    }

    private companion object {
        val log = Logger("PhoneState")
        const val CALL_ID = "phone"
        const val NUMBER_WAIT_MS = 600L
    }
}
