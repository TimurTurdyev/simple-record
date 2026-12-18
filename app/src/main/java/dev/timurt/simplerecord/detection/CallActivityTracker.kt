package dev.timurt.simplerecord.detection

enum class CallPhase { Ringing, Dialing, Active, Holding, Ended }

/**
 * Folds individual calls into one "call activity": it starts when any call becomes active
 * and ends when no call is active or on hold. Second calls and conference merges keep it going.
 * A call [isTracked] rejects neither opens nor extends an activity, so a cellular call over it still gets recorded.
 * When the call that opened the activity leaves and the rest go another route, the activity starts over:
 * the capture is chosen by the route, and a messenger's one cannot hear a cellular call.
 * Not thread-safe: feed it from one thread.
 */
class CallActivityTracker(
    private val isTracked: (CallInfo) -> Boolean = { true },
    private val emit: (CallEvent) -> Unit,
) {
    private class Tracked(val info: CallInfo, val phase: CallPhase)

    private val calls = LinkedHashMap<String, Tracked>()
    private var inActivity = false
    private val ignored = HashSet<String>()
    private var lead: String? = null
    private var leadRoute = CallRoute.Cellular

    val isInActivity: Boolean get() = inActivity

    private val seen = HashSet<String>()

    /**
     * Calls that were active or on hold in the current activity, or the last one once it ended: more than one is
     * a conference or a second call. A merged conference is a call of its own over its members and does not count.
     */
    @Volatile var parties = 0
        private set

    fun update(id: String, info: CallInfo, phase: CallPhase, conference: Boolean = false) {
        if (phase == CallPhase.Ended) {
            remove(id)
            return
        }
        if (!isTracked(info)) {
            ignore(id, info, phase)
            return
        }
        calls[id] = Tracked(info, phase)
        if (!inActivity && phase == CallPhase.Active) open(id, info)
        if (inActivity && !conference && (phase == CallPhase.Active || phase == CallPhase.Holding) && seen.add(id)) parties = seen.size
        checkEnd()
    }

    fun remove(id: String) {
        calls.remove(id)
        ignored.remove(id)
        checkEnd()
    }

    /** Drops every call except those [keep] accepts by id: the source going away knows only its own calls. */
    fun reset(keep: (String) -> Boolean = { false }) {
        calls.keys.retainAll(keep)
        ignored.retainAll(keep)
        checkEnd()
    }

    fun has(id: String): Boolean = id in calls

    /**
     * Whether another tracked messenger call than [exceptId] may be the same as one of [app]: then it is one call
     * reported by two sources. An unknown app matches any messenger.
     */
    fun tracksMessenger(app: String?, exceptId: String): Boolean = calls.any { (id, call) ->
        id != exceptId && call.info.route == CallRoute.Messenger && (app == null || call.info.app == null || call.info.app == app)
    }

    private fun open(id: String, info: CallInfo) {
        inActivity = true
        lead = id
        leadRoute = info.route
        seen.clear()
        emit(CallEvent.ActivityStarted(info))
    }

    private fun ignore(id: String, info: CallInfo, phase: CallPhase) {
        calls.remove(id)
        if (phase == CallPhase.Active && ignored.add(id)) emit(CallEvent.Ignored(info))
        checkEnd()
    }

    private fun checkEnd() {
        if (!inActivity) return
        val ongoing = calls.entries.filter { it.value.phase == CallPhase.Active || it.value.phase == CallPhase.Holding }
        if (ongoing.isEmpty()) {
            inActivity = false
            lead = null
            emit(CallEvent.ActivityEnded)
            return
        }
        if (lead in calls) return
        val next = ongoing.firstOrNull { it.value.phase == CallPhase.Active } ?: ongoing.first()
        if (next.value.info.route == leadRoute) {
            lead = next.key
            return
        }
        emit(CallEvent.ActivityEnded)
        open(next.key, next.value.info)
        if (seen.add(next.key)) parties = seen.size
    }
}
