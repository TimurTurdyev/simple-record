package dev.timurt.simplerecord.settings.ui

import dev.timurt.simplerecord.core.shell.ShellHealth
import dev.timurt.simplerecord.detection.CallRoute
import dev.timurt.simplerecord.detection.DetectionMode
import dev.timurt.simplerecord.recording.monitor.CaptureVerdicts
import dev.timurt.simplerecord.recording.policy.CaptureDecision
import dev.timurt.simplerecord.recording.policy.CapturePolicy
import dev.timurt.simplerecord.recording.policy.CapturePrefs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What this phone does with calls, as text to send with a bug report: no numbers, no network names. */
data class CompatibilityReport(
    val appVersion: String,
    val manufacturer: String,
    val model: String,
    val release: String,
    val sdk: Int,
    val display: String,
    val detection: DetectionMode,
    val ongoingCalls: Boolean,
    val capture: CapturePrefs,
    val verdicts: List<CaptureVerdicts.Verdict>,
    val shell: ShellHealth?,
) {
    /** The plan for each route, or why it is skipped. */
    fun plans(): Map<CallRoute, String> = CallRoute.entries.associateWith { route ->
        when (val d = CapturePolicy.decide(route, capture, sdk)) {
            is CaptureDecision.Record -> d.plan.name
            is CaptureDecision.Skip -> "skip: ${d.reason.name}"
        }
    }

    fun text(): String = buildString {
        appendLine("Simple Record $appVersion")
        appendLine("Phone: $manufacturer $model")
        appendLine("Android: $release (SDK $sdk), build $display")
        appendLine("Detection: $detection, ongoing calls access: ${yes(ongoingCalls)}")
        appendLine(
            "Capture: engine ${capture.engine}, phone calls ${capture.cellularSource}, " +
                "Wi-Fi calls ${capture.wifiCallingSource}, messengers ${if (capture.recordMessengers) "on" else "off"}",
        )
        appendLine("Plans: " + plans().entries.joinToString { (route, plan) -> "$route=$plan" })
        val s = shell
        if (s == null) {
            appendLine("Shell: not running")
        } else {
            appendLine(
                "Shell: up, captures ${s.captures}, now ${s.captureEngine ?: "idle"}, last end ${s.lastEndReason}, " +
                    "guard ${if (s.guardEnabled) "on" else "off"}, known networks ${s.guardKnownNetworks}, " +
                    "restores ${s.guardRestores}, network unknown ${yes(s.guardNetworkUnknown)}",
            )
        }
        if (verdicts.isEmpty()) {
            appendLine("Calls: none checked yet")
        } else {
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
            verdicts.asReversed().forEach { v -> appendLine("Call ${time.format(Date(v.atMs))}: ${v.route} ${v.plan} ${v.verdict}") }
        }
    }.trimEnd()

    private fun yes(on: Boolean) = if (on) "yes" else "no"
}
