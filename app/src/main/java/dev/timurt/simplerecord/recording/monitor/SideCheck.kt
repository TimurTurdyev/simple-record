package dev.timurt.simplerecord.recording.monitor

import kotlin.math.max

enum class SideVerdict { Both, Identical, OnlyLeft, OnlyRight, Silent }

/**
 * Whether both sides of a call made it into a stereo recording. A live side is never digital zero, so one
 * channel at zero for [windowMs] while the other sounds means a side is lost, or the microphone is muted.
 */
class SideCheck(windowMs: Long = 20_000, private val zeroPeak: Float = 4f / 32768, private val sameDiff: Float = 4f / 32768) {
    private val left = SilenceDetector(windowMs, zeroPeak)
    private val right = SilenceDetector(windowMs, zeroPeak)
    private var leftMax = 0f
    private var rightMax = 0f
    private var maxDiff = 0f

    var blocks = 0L
        private set

    var oneSideSilent = false
        private set

    val rightSilent: Boolean get() = right.silent

    /** One decoded stereo block: channel peaks and the largest |L - R|, all 0..1. Returns true when [oneSideSilent] changed. */
    fun feed(leftPeak: Float, rightPeak: Float, diffPeak: Float, durationMs: Long): Boolean {
        blocks++
        leftMax = max(leftMax, leftPeak)
        rightMax = max(rightMax, rightPeak)
        maxDiff = max(maxDiff, diffPeak)
        left.feed(leftPeak, durationMs)
        right.feed(rightPeak, durationMs)
        val was = oneSideSilent
        oneSideSilent = left.silent != right.silent
        return oneSideSilent != was
    }

    fun verdict(): SideVerdict = when {
        leftMax <= zeroPeak && rightMax <= zeroPeak -> SideVerdict.Silent
        maxDiff <= sameDiff -> SideVerdict.Identical
        rightMax <= zeroPeak -> SideVerdict.OnlyLeft
        leftMax <= zeroPeak -> SideVerdict.OnlyRight
        else -> SideVerdict.Both
    }

    fun reset() {
        left.reset()
        right.reset()
        leftMax = 0f
        rightMax = 0f
        maxDiff = 0f
        blocks = 0
        oneSideSilent = false
    }
}
