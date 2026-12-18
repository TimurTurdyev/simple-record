package dev.timurt.simplerecord.shell.voip

/**
 * Tells a messenger call from the audio state: the mode is MODE_IN_COMMUNICATION and someone else records
 * VOICE_COMMUNICATION. A call starts after the signal held [startHoldMs] and ends after [endHoldMs] without it,
 * so WhatsApp dropping the mode for a few seconds at the start stays one call. A mode without a recording
 * (a Telegram attempt that never connects) is not a call. Pure: feed it events and ticks with the time.
 */
class VoipCallState(
    /** Recorders that never count: this shell process and the app itself. */
    private val ownPackages: Set<String>,
    private val startHoldMs: Long = 2_000,
    private val endHoldMs: Long = 5_000,
) {
    sealed interface Change {
        val pkg: String?

        data class Started(override val pkg: String?, val sinceMs: Long) : Change
        data class Ended(override val pkg: String?, val durationMs: Long) : Change
    }

    private var inCommunication = false
    private var recorder: String? = null
    private var recording = false

    private var pendingPkg: String? = null
    private var signalSince = -1L
    private var lostSince = -1L

    var activePkg: String? = null
        private set
    var active = false
        private set
    var activeSinceMs = 0L
        private set

    /** Whether time matters now: something is pending or a call is on. Idle needs no ticks. */
    val needsTicks: Boolean get() = active || signalSince >= 0

    fun onMode(inCommunication: Boolean, nowMs: Long): List<Change> {
        this.inCommunication = inCommunication
        return evaluate(nowMs)
    }

    /** Packages of the active VOICE_COMMUNICATION recordings; null where Android hides the package. */
    fun onRecordings(packages: List<String?>, nowMs: Long): List<Change> {
        val foreign = packages.filter { it == null || it !in ownPackages }
        recording = foreign.isNotEmpty()
        recorder = foreign.firstOrNull { it != null }
        return evaluate(nowMs)
    }

    fun tick(nowMs: Long): List<Change> = evaluate(nowMs)

    private fun evaluate(now: Long): List<Change> {
        val changes = ArrayList<Change>(2)
        val signal = inCommunication && recording
        val pkg = recorder
        if (active) {
            val sameCall = signal && (pkg == null || activePkg == null || pkg == activePkg)
            if (sameCall) {
                lostSince = -1
            } else {
                if (lostSince < 0) lostSince = now
                if (now - lostSince >= endHoldMs) {
                    active = false
                    lostSince = -1
                    changes += Change.Ended(activePkg, now - activeSinceMs)
                }
            }
        }
        if (!signal) {
            signalSince = -1
        } else if (signalSince < 0 || pkg != pendingPkg) {
            signalSince = now
            pendingPkg = pkg
        }
        if (!active && signal && now - signalSince >= startHoldMs) {
            active = true
            activePkg = pkg
            activeSinceMs = signalSince
            changes += Change.Started(pkg, signalSince)
        }
        return changes
    }
}
