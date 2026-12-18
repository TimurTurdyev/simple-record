package dev.timurt.simplerecord.recording.monitor

import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.detection.CallRoute
import dev.timurt.simplerecord.recording.policy.CapturePlan
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** The last [KEEP] call outcomes, without numbers, for the compatibility report. */
class CaptureVerdicts(private val file: File, private val scope: CoroutineScope, private val io: CoroutineDispatcher) {
    data class Verdict(val atMs: Long, val route: CallRoute, val plan: CapturePlan, val verdict: SideVerdict)

    private val mutex = Mutex()

    fun record(route: CallRoute, plan: CapturePlan, verdict: SideVerdict, atMs: Long = System.currentTimeMillis()) {
        log.i { "route=$route plan=$plan verdict=$verdict" }
        scope.launch(io) {
            mutex.withLock {
                val items = (load() + Verdict(atMs, route, plan, verdict)).takeLast(KEEP)
                runCatching { file.writeText(JSONArray(items.map(::toJson)).toString()) }
                    .onFailure { log.w(it) { "verdicts not saved" } }
            }
        }
    }

    suspend fun recent(): List<Verdict> = withContext(io) { mutex.withLock { load() } }

    private fun load(): List<Verdict> = runCatching {
        if (!file.exists()) return emptyList()
        val array = JSONArray(file.readText())
        (0 until array.length()).mapNotNull { i ->
            val o = array.getJSONObject(i)
            runCatching {
                Verdict(o.getLong("at"), CallRoute.valueOf(o.getString("route")), CapturePlan.valueOf(o.getString("plan")), SideVerdict.valueOf(o.getString("verdict")))
            }.getOrNull()
        }
    }.getOrElse {
        log.w(it) { "verdicts unreadable, starting over" }
        emptyList()
    }

    private fun toJson(v: Verdict) = JSONObject()
        .put("at", v.atMs).put("route", v.route.name).put("plan", v.plan.name).put("verdict", v.verdict.name)

    private companion object {
        val log = Logger("SideCheck")
        const val KEEP = 10
    }
}
