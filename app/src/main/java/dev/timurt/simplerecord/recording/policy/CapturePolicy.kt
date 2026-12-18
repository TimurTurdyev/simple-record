package dev.timurt.simplerecord.recording.policy

import dev.timurt.simplerecord.detection.CallRoute

enum class CapturePlan {
    ScrcpyVoiceCall,
    DirectVoiceCall,
    /** Uplink in the left channel, downlink in the right one. */
    DirectSplit,
    /** The microphone plus the messenger's playback, Android 14+. */
    DirectMessenger,
}

enum class SkipReason { MessengersOff, NeedsAndroid14 }

sealed interface CaptureDecision {
    /** [note] says why the plan differs from what the settings ask for. */
    data class Record(val plan: CapturePlan, val note: String? = null) : CaptureDecision
    data class Skip(val reason: SkipReason) : CaptureDecision
}

/** Which source records a call, by its route, the settings and the Android version. */
object CapturePolicy {
    /** Shell gets CAPTURE_VOICE_COMMUNICATION_OUTPUT for a messenger's playback only from Android 14. */
    const val MESSENGER_MIN_SDK = 34

    fun tracks(route: CallRoute, prefs: CapturePrefs, sdkInt: Int): Boolean =
        decide(route, prefs, sdkInt) is CaptureDecision.Record

    fun decide(route: CallRoute, prefs: CapturePrefs, sdkInt: Int): CaptureDecision = when (route) {
        CallRoute.Cellular -> cellular(prefs)
        CallRoute.WifiCalling -> wifiCalling(prefs, sdkInt)
        CallRoute.Messenger -> messenger(prefs, sdkInt)
    }

    private fun cellular(prefs: CapturePrefs, note: String? = null): CaptureDecision.Record {
        if (prefs.engine == CaptureEngine.Scrcpy) {
            val splitNote = "split sources need the own engine".takeIf { prefs.cellularSource == CellularSource.Split }
            return CaptureDecision.Record(CapturePlan.ScrcpyVoiceCall, note ?: splitNote)
        }
        val plan = when (prefs.cellularSource) {
            CellularSource.VoiceCall -> CapturePlan.DirectVoiceCall
            CellularSource.Split -> CapturePlan.DirectSplit
        }
        return CaptureDecision.Record(plan, note)
    }

    private fun wifiCalling(prefs: CapturePrefs, sdkInt: Int): CaptureDecision {
        if (prefs.wifiCallingSource == WifiCallingSource.VoiceCall) return cellular(prefs)
        if (sdkInt < MESSENGER_MIN_SDK) return cellular(prefs, "wifi calling as a messenger needs Android 14")
        return CaptureDecision.Record(CapturePlan.DirectMessenger)
    }

    // The version first: below Android 14 the setting is greyed out, and the user hears once why.
    private fun messenger(prefs: CapturePrefs, sdkInt: Int): CaptureDecision {
        if (sdkInt < MESSENGER_MIN_SDK) return CaptureDecision.Skip(SkipReason.NeedsAndroid14)
        if (!prefs.recordMessengers) return CaptureDecision.Skip(SkipReason.MessengersOff)
        return CaptureDecision.Record(CapturePlan.DirectMessenger)
    }
}
