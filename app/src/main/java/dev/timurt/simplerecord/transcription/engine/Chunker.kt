package dev.timurt.simplerecord.transcription.engine

/** Joins VAD ranges into chunks like GigaAM's long-form mode: a new one past [softMax], never past [hardMax]. */
class Chunker(private val softMax: Long, private val hardMax: Long) {
    private var current: LongRange? = null

    /** Returns the chunk closed by [range], if any. */
    fun add(range: LongRange): LongRange? {
        val c = current
        if (c == null) {
            current = range
            return null
        }
        if (c.last + 1 - c.first > softMax || range.last + 1 - c.first > hardMax) {
            current = range
            return c
        }
        current = c.first..range.last
        return null
    }

    /** Closes the chunk once [now] is more than [idle] past its end: its samples must not leave the window. */
    fun closeIfIdle(now: Long, idle: Long): LongRange? =
        current?.takeIf { now - (it.last + 1) > idle }?.also { current = null }

    fun flush(): LongRange? = current.also { current = null }
}
