package dev.timurt.simplerecord.tasks

import dev.timurt.simplerecord.transcription.engine.Segment

/**
 * Hands out the phrases heard while dictating into a note, each once: the note open on screen puts them at its
 * cursor; the ones it never got go under the note's text when the voice note ends.
 */
class NoteDictation {
    private var target: String? = null
    private var placed = 0
    private var open: String? = null

    /** A voice note starts; [task] is the note it goes into, null for a note of the recorder's own. */
    @Synchronized
    fun start(task: String?) {
        target = task
        placed = 0
    }

    @Synchronized
    fun open(id: String) {
        open = id
    }

    @Synchronized
    fun close(id: String) {
        if (open == id) open = null
    }

    /** The phrases of [lines] the note [id] has not got yet. */
    @Synchronized
    fun take(id: String, lines: List<Segment>): List<Segment> {
        if (target != id) return emptyList()
        return lines.drop(placed).also { placed = maxOf(placed, lines.size) }
    }

    /** The voice note into [id] ended: the phrases nobody put in, unless the note is open and puts them in itself. */
    @Synchronized
    fun rest(id: String, lines: List<Segment>): List<Segment> = if (open == id) emptyList() else take(id, lines)
}
