package dev.timurt.simplerecord.recording.output

/**
 * Maps encoder timestamps to file timestamps starting at zero.
 * Output is strictly increasing; jumps larger than [maxJumpUs] are collapsed to one frame.
 */
class PtsMapper(
    private val maxJumpUs: Long = 5_000_000L,
    private val frameUs: Long = 20_000L,
    private val onJump: (deltaUs: Long) -> Unit = {},
) {
    private var base = Long.MIN_VALUE
    private var offset = 0L
    private var last = -1L

    val lastPtsUs: Long get() = last

    fun map(streamPtsUs: Long): Long {
        if (base == Long.MIN_VALUE) base = streamPtsUs
        var out = streamPtsUs - base + offset
        if (last >= 0) {
            val delta = out - last
            if (delta > maxJumpUs || delta < -maxJumpUs) {
                onJump(delta)
                offset -= delta - frameUs
                out = last + frameUs
            } else if (out <= last) {
                out = last + 1
            }
        }
        last = out
        return out
    }
}
