package dev.timurt.simplerecord.transcription.engine

/**
 * [alt] is what the other model heard in this place when the two disagree: another word, or empty when it heard
 * nothing. Null when they agree or only one model ran.
 */
data class Word(val startMs: Long, val text: String, val alt: String? = null)

/** Who speaks in a call recorded with each side in its own channel: the left channel is the owner. */
enum class Side { Me, Them }

/** [side] is null when the recording mixes both sides into one sound. */
data class Segment(val startMs: Long, val endMs: Long, val words: List<Word>, val side: Side? = null) {
    val text: String get() = words.joinToString(" ") { it.text }
}

object Words {
    /**
     * Joins BPE pieces into words. A piece starting with a space opens a new word,
     * punctuation comes as its own piece and sticks to the previous word.
     * [timesSec] are relative to the decoded chunk, which starts at [offsetMs].
     */
    fun assemble(tokens: Array<String>, timesSec: FloatArray, offsetMs: Long): List<Word> {
        val words = ArrayList<Word>()
        val text = StringBuilder()
        var start = -1L
        fun close() {
            if (text.isNotEmpty()) words += Word(start, text.toString())
            text.clear()
            start = -1
        }
        tokens.forEachIndexed { i, token ->
            val at = offsetMs + ((timesSec.getOrNull(i) ?: 0f) * 1000).toLong()
            if (token.startsWith(' ')) close()
            val piece = token.trim()
            if (piece.isEmpty()) return@forEachIndexed
            if (start < 0) start = at
            text.append(piece)
        }
        close()
        return words
    }

    /**
     * Splits a recognised chunk into lines for reading: at a pause longer than [pauseMs] between word starts,
     * or after a sentence once the line is longer than [longMs]. A 20 s paragraph would mix both speakers.
     */
    fun lines(words: List<Word>, endMs: Long, pauseMs: Long = PAUSE_MS, longMs: Long = LONG_LINE_MS): List<Segment> {
        if (words.isEmpty()) return emptyList()
        val lines = ArrayList<Segment>()
        var from = 0
        for (i in 1 until words.size) {
            val gap = words[i].startMs - words[i - 1].startMs
            val sentenceEnd = words[i - 1].text.last() in ".?!"
            if (gap > pauseMs || (sentenceEnd && words[i].startMs - words[from].startMs > longMs)) {
                lines += Segment(words[from].startMs, words[i].startMs, words.subList(from, i).toList())
                from = i
            }
        }
        lines += Segment(words[from].startMs, endMs, words.subList(from, words.size).toList())
        return lines
    }

    private const val PAUSE_MS = 1_200L
    private const val LONG_LINE_MS = 8_000L

    /** One word per line, `startMs<TAB>text[<TAB>alt]`; a word holds no tab or line break, a dash reply holds a space. */
    fun encode(words: List<Word>): String = words.joinToString("\n") { w -> "${w.startMs}\t${w.text}" + (w.alt?.let { "\t$it" } ?: "") }

    fun decode(encoded: String): List<Word> = encoded.lineSequence().mapNotNull { line ->
        val parts = line.split('\t')
        if (parts.size < 2) return@mapNotNull null
        parts[0].toLongOrNull()?.let { Word(it, parts[1], parts.getOrNull(2)) }
    }.toList()
}
