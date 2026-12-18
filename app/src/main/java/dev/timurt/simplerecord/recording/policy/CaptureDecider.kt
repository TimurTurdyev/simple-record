package dev.timurt.simplerecord.recording.policy

import dev.timurt.simplerecord.detection.CallRoute

/**
 * The one decision about a call, from one settings snapshot: the tracker asks whether to track it,
 * the coordinator which plan records it. Two reads of the settings could disagree mid-change.
 */
class CaptureDecider(private val prefs: () -> CapturePrefs?, private val sdkInt: Int) {
    fun decide(route: CallRoute): CaptureDecision = CapturePolicy.decide(route, prefs() ?: UNLOADED, sdkInt)

    fun tracks(route: CallRoute): Boolean = decide(route) is CaptureDecision.Record

    private companion object {
        // Until the settings load, every call the phone can record is tracked: a missed call is worse than a file nobody wanted.
        val UNLOADED = CapturePrefs()
    }
}
