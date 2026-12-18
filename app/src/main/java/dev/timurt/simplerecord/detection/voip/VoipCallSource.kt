package dev.timurt.simplerecord.detection.voip

import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.core.shell.VoipCall
import dev.timurt.simplerecord.detection.CallActivityTracker
import dev.timurt.simplerecord.detection.CallDirection
import dev.timurt.simplerecord.detection.CallInfo
import dev.timurt.simplerecord.detection.CallPhase
import dev.timurt.simplerecord.detection.CallRoute
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Messenger calls the shell process noticed by the audio mode, fed to the same tracker as Telecom's calls,
 * whichever detection mode is on. Whether they get recorded is the tracker's isTracked decision.
 */
class VoipCallSource(
    private val calls: Flow<VoipCall>,
    private val tracker: CallActivityTracker,
    /** Main: the tracker is fed from one thread. */
    private val mainScope: CoroutineScope,
) {
    private val leases = HashMap<String, Job>()
    /** Calls Telecom reports too (Meet, Signal): left to Telecom until the shell says they ended. */
    private val shadowed = HashSet<String>()

    fun start() {
        mainScope.launch { calls.collect(::on) }
    }

    private fun on(call: VoipCall) {
        val id = idOf(call.pkg)
        if (!call.started) {
            log.i { "messenger call ended app=${call.pkg}" }
            leases.remove(id)?.cancel()
            forget(id)
            return
        }
        renew(id)
        if (id in shadowed) return
        if (tracker.tracksMessenger(call.pkg, exceptId = id)) {
            log.d { "messenger call of ${call.pkg} is already known from Telecom" }
            shadowed += id
            tracker.remove(id)
            return
        }
        // The shell repeats a running call every few seconds; the tracker takes repeats as no change.
        tracker.update(id, CallInfo(null, CallDirection.Unknown, call.startedAtMs, CallRoute.Messenger, call.pkg, call.peer), CallPhase.Active)
    }

    // The shell repeats a running call; silence means its end was lost with the shell process.
    private fun renew(id: String) {
        leases.remove(id)?.cancel()
        leases[id] = mainScope.launch {
            delay(LEASE_MS)
            log.w { "messenger call $id expired: no word from the shell for ${LEASE_MS / 1000}s" }
            leases.remove(id)
            forget(id)
        }
    }

    private fun forget(id: String) {
        shadowed -= id
        tracker.remove(id)
    }

    companion object {
        private val log = Logger("VoipCalls")
        private const val PREFIX = "voip:"
        private const val LEASE_MS = 35_000L

        private fun idOf(pkg: String?) = PREFIX + (pkg ?: "unknown")

        /** Calls of this source survive Telecom unbinding the InCallService. */
        fun owns(id: String): Boolean = id.startsWith(PREFIX)
    }
}
