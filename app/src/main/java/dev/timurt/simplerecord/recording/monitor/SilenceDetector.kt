package dev.timurt.simplerecord.recording.monitor

/**
 * Tells a broken capture from a quiet call. A live line is never digital zero: even a pause carries noise
 * or the network's comfort noise. Zeros for [windowMs] in a row mean the system hands us empty audio.
 */
class SilenceDetector(private val windowMs: Long = 20_000, private val zeroPeak: Float = 4f / 32768) {
    private var zeroRunMs = 0L

    var silent = false
        private set

    /** Feeds one decoded block: its peak amplitude (0..1) and length. Returns true when [silent] changed. */
    fun feed(peak: Float, durationMs: Long): Boolean {
        val was = silent
        if (peak <= zeroPeak) {
            zeroRunMs += durationMs
            if (zeroRunMs >= windowMs) silent = true
        } else {
            zeroRunMs = 0
            silent = false
        }
        return silent != was
    }

    fun reset() {
        zeroRunMs = 0
        silent = false
    }
}
