package dev.timurt.simplerecord.library.imports

import dev.timurt.simplerecord.detection.CallDirection
import kotlin.math.abs
import kotlin.math.max

/** One row of the system call log. */
data class LogCall(val startedAtMs: Long, val durationMs: Long, val number: String?, val direction: CallDirection)

/** Finds the call a foreign recording belongs to, so its name gets the number and direction right. */
object CallLogMatch {
    const val START_TOLERANCE_MS = 3 * 60_000L
    private const val MIN_DURATION_TOLERANCE_MS = 10_000L

    sealed interface Result {
        data class Found(val call: LogCall) : Result
        data object None : Result
        /** More than one call fits: better a file without a number than with a wrong one. */
        data object Ambiguous : Result
        /** We recorded this call ourselves, so the foreign file would be a duplicate. */
        data class OwnRecording(val call: LogCall) : Result
    }

    /**
     * [startMs] is the start from the file name; without it the file's mtime minus its length stands in.
     * [number] from the name narrows the candidates when the log has numbers. [ownRecording] says whether
     * one of our files already holds a call.
     */
    fun match(
        startMs: Long?,
        mtimeMs: Long,
        fileDurationMs: Long,
        number: String?,
        calls: List<LogCall>,
        ownRecording: (LogCall) -> Boolean = { false },
    ): Result {
        val start = startMs ?: (mtimeMs - fileDurationMs)
        val durationTolerance = max(MIN_DURATION_TOLERANCE_MS, fileDurationMs / 10)
        val candidates = calls.filter { call ->
            abs(call.startedAtMs - start) <= START_TOLERANCE_MS &&
                abs(call.durationMs - fileDurationMs) <= durationTolerance &&
                sameNumber(number, call.number)
        }
        val call = when (candidates.size) {
            0 -> return Result.None
            1 -> candidates.single()
            else -> return Result.Ambiguous
        }
        return if (ownRecording(call)) Result.OwnRecording(call) else Result.Found(call)
    }

    /** Unknown on either side is no reason to refuse; the last ten digits ignore country prefixes. */
    fun sameNumber(a: String?, b: String?): Boolean {
        val x = a?.filter { it.isDigit() }?.takeLast(10)
        val y = b?.filter { it.isDigit() }?.takeLast(10)
        if (x.isNullOrEmpty() || y.isNullOrEmpty()) return true
        return x == y
    }
}
