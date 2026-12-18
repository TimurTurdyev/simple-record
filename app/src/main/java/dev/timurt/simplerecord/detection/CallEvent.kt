package dev.timurt.simplerecord.detection

/** [Memo] is a voice note from the dictaphone, not a call. */
enum class CallDirection { Incoming, Outgoing, Unknown, Memo }

/** How the call reaches the phone: it decides which audio source can hear it. */
enum class CallRoute { Cellular, WifiCalling, Messenger }

data class CallInfo(
    val number: String?,
    val direction: CallDirection,
    val startedAtMs: Long,
    val route: CallRoute = CallRoute.Cellular,
    /** Package of the messenger for [CallRoute.Messenger], when known. */
    val app: String? = null,
    /** The other side's name when the call has no number to look up: what a messenger's call notification shows. */
    val peer: String? = null,
)

sealed interface CallEvent {
    /** At least one call became active: start recording. */
    data class ActivityStarted(val call: CallInfo) : CallEvent

    /** No calls remain: stop recording. */
    data object ActivityEnded : CallEvent

    /** A call became active but is not to be recorded; sent once per call and never opens an activity. */
    data class Ignored(val call: CallInfo) : CallEvent
}
