package dev.timurt.simplerecord.detection.incall

import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.telecom.PhoneAccount
import dev.timurt.simplerecord.App
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.detection.CallDirection
import dev.timurt.simplerecord.detection.CallInfo
import dev.timurt.simplerecord.detection.CallPhase
import dev.timurt.simplerecord.detection.CallRoute
import dev.timurt.simplerecord.detection.voip.VoipCallSource

/**
 * Non-UI InCallService bound by Telecom for every call once manage_ongoing_calls is allowed.
 * Self-managed calls come too (Google Meet and the like); WhatsApp and Telegram never register with Telecom.
 */
class RecordingInCallService : InCallService() {
    private val callEvents get() = (application as App).container.callEvents
    private val tracker get() = callEvents.tracker
    private val firstSeen = HashMap<String, Long>()

    private val callback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) = report(call)
        override fun onDetailsChanged(call: Call, details: Call.Details) = report(call)
    }

    override fun onCallAdded(call: Call) {
        log.d { "call added ${idOf(call)} state=${stateOf(call)}" }
        call.registerCallback(callback)
        report(call)
    }

    override fun onCallRemoved(call: Call) {
        log.d { "call removed ${idOf(call)}" }
        call.unregisterCallback(callback)
        firstSeen.remove(idOf(call))
        tracker.remove(idOf(call))
    }

    // Still delivered on every version; onMuteStateChanged exists only from Android 14.
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onCallAudioStateChanged(audioState: CallAudioState) {
        callEvents.setMuted(audioState.isMuted)
    }

    override fun onDestroy() {
        log.i { "unbound by Telecom" }
        callEvents.setMuted(null)
        tracker.reset(keep = VoipCallSource::owns)
        super.onDestroy()
    }

    private fun report(call: Call) {
        val id = idOf(call)
        val details = call.details
        val direction = when (details.callDirection) {
            Call.Details.DIRECTION_INCOMING -> CallDirection.Incoming
            Call.Details.DIRECTION_OUTGOING -> CallDirection.Outgoing
            else -> CallDirection.Unknown
        }
        // Telecom keeps creationTimeMillis across our process restarts, so a restarted recording keeps its name.
        val started = details.creationTimeMillis.takeIf { it > 0 } ?: firstSeen.getOrPut(id) { System.currentTimeMillis() }
        val route = routeOf(details)
        val app = if (route == CallRoute.Messenger) details.accountHandle?.componentName?.packageName else null
        // A messenger's handle can be its own user id; only a tel: handle is a phone number.
        val number = details.handle?.takeIf { it.scheme == PhoneAccount.SCHEME_TEL }?.schemeSpecificPart
        val info = CallInfo(number, direction, started, route, app)
        val phase = phaseOf(stateOf(call))
        val conference = details.hasProperty(Call.Details.PROPERTY_CONFERENCE)
        log.d { "call $id state=${stateOf(call)} -> $phase route=$route app=$app" }
        tracker.update(id, info, phase, conference)
    }

    private fun routeOf(details: Call.Details): CallRoute = when {
        details.hasProperty(Call.Details.PROPERTY_SELF_MANAGED) -> CallRoute.Messenger
        // A carrier or SIP call with VoIP audio is still a phone call: it must not be dropped with the messengers.
        details.hasProperty(Call.Details.PROPERTY_WIFI) || details.hasProperty(Call.Details.PROPERTY_VOIP_AUDIO_MODE) -> CallRoute.WifiCalling
        else -> CallRoute.Cellular
    }

    @Suppress("DEPRECATION")
    private fun stateOf(call: Call): Int = call.state

    private fun phaseOf(state: Int): CallPhase = when (state) {
        Call.STATE_ACTIVE -> CallPhase.Active
        Call.STATE_HOLDING -> CallPhase.Holding
        Call.STATE_RINGING, Call.STATE_NEW -> CallPhase.Ringing
        Call.STATE_DIALING, Call.STATE_CONNECTING, Call.STATE_PULLING_CALL, Call.STATE_SELECT_PHONE_ACCOUNT -> CallPhase.Dialing
        Call.STATE_DISCONNECTING, Call.STATE_DISCONNECTED -> CallPhase.Ended
        else -> CallPhase.Dialing
    }

    private fun idOf(call: Call) = System.identityHashCode(call).toString(16)

    private companion object {
        val log = Logger("InCall")
    }
}
