package dev.timurt.simplerecord.tasks

/** The words said around a moment of a conversation, so a short task like "продолжить" can be judged without listening. */
object Quotes {
    /** A word with its time, or a whole line where the words have no times of their own. */
    data class Piece(val startMs: Long, val text: String)

    /** One speaker's line: its words stay together, so two sides talking at once do not get shuffled into each other. */
    data class Line(val startMs: Long, val words: List<Piece>)

    fun around(lines: List<Line>, atMs: Long): String? {
        val window = (atMs - BEFORE_MS)..(atMs + AFTER_MS)
        val sorted = lines.sortedBy { it.startMs }
        val near = sorted.mapNotNull { line ->
            line.words.filter { it.startMs in window }.sortedBy { it.startMs }.joinToString(" ") { it.text.trim() }.trim().takeIf { it.isNotEmpty() }
        }
        val chosen = near.ifEmpty { listOfNotNull(sorted.lastOrNull { it.startMs <= atMs }?.words?.joinToString(" ") { it.text.trim() }?.trim()) }
        val text = chosen.joinToString(" ").trim()
        if (text.isEmpty()) return null
        return if (text.length <= MAX_CHARS) text else text.take(MAX_CHARS).substringBeforeLast(' ') + "..."
    }

    private const val BEFORE_MS = 3_000L
    private const val AFTER_MS = 6_000L
    private const val MAX_CHARS = 160
}
