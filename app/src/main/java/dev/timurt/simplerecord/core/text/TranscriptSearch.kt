package dev.timurt.simplerecord.core.text

import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Where in a transcript a short text was said: the most alike window of three replies, then the most alike run of three
 * pieces inside it, since a monologue without pauses is one long reply. The same search as Simple Talk's summary times.
 */
object TranscriptSearch {
    /** A timed piece of a transcript; pieces of one speaker with a short pause between them make a reply. */
    data class Piece(val startMs: Long, val endMs: Long, val speaker: String, val text: String)

    /** The start of the place of every text; null when the text shares nothing with the transcript. */
    fun find(texts: List<String>, transcript: List<Piece>): List<Long?> {
        val pieces = transcript.filter { it.text.isNotBlank() }
        val replies = replies(pieces)
        if (texts.isEmpty() || replies.isEmpty()) return texts.map { null }
        val own = replies.map { grams(it.text.toString()) }
        val windowCount = maxOf(1, replies.size - WINDOW + 1)
        // Summed again where needed: kept, the windows hold every gram of the talk three times.
        fun window(i: Int) = sum(own.subList(i, minOf(own.size, i + WINDOW)))
        val queries = texts.map(::grams)
        // How rare a gram is counts over the windows and the texts together.
        val df = HashMap<String, Int>()
        for (i in 0 until windowCount) for (g in window(i).keys) df.merge(g, 1, Int::plus)
        for (q in queries) for (g in q.keys) df.merge(g, 1, Int::plus)
        val n = (windowCount + queries.size).toDouble()
        val wanted = queries.map { weights(it, df, n) }
        val scores = Array(texts.size) { DoubleArray(windowCount) }
        for (i in 0 until windowCount) {
            val w = weights(window(i), df, n)
            wanted.forEachIndexed { q, qw -> scores[q][i] = dot(qw, w) }
        }
        return wanted.mapIndexed { q, qw ->
            val best = scores[q].indices.maxBy { scores[q][it] }
            if (scores[q][best] <= 0) return@mapIndexed null
            val from = replies[best].first
            val to = replies[minOf(best + WINDOW, replies.size) - 1].last
            if (to - from + 1 <= WINDOW) return@mapIndexed replies[best].startMs
            val inside = (from..to).map { grams(pieces[it].text) }
            var top = 0.0
            var at = replies[best].startMs
            for (k in 0..inside.size - WINDOW) {
                val s = dot(qw, weights(sum(inside.subList(k, k + WINDOW)), df, n))
                if (s > top) {
                    top = s
                    at = pieces[from + k].startMs
                }
            }
            at
        }
    }

    private class Reply(val startMs: Long, var endMs: Long, val speaker: String, val text: StringBuilder, val first: Int, var last: Int)

    private fun replies(pieces: List<Piece>): List<Reply> {
        val out = ArrayList<Reply>()
        pieces.forEachIndexed { i, p ->
            val last = out.lastOrNull()
            if (last != null && last.speaker == p.speaker && p.startMs - last.endMs < PAUSE_JOIN_MS) {
                last.text.append(' ').append(p.text.trim())
                last.endMs = p.endMs
                last.last = i
            } else {
                out += Reply(p.startMs, p.endMs, p.speaker, StringBuilder(p.text.trim()), i, i)
            }
        }
        return out
    }

    /** Pieces of 3-5 letters of every word with a space at both ends; a word no longer than the piece counts whole, once. */
    private fun grams(text: String): Map<String, Int> {
        val out = HashMap<String, Int>()
        for (word in text.lowercase().split(SPACE)) {
            if (word.isEmpty()) continue
            val w = " $word "
            for (len in 3..5) {
                if (w.length <= len) {
                    out.merge(w, 1, Int::plus)
                    break
                }
                for (at in 0..w.length - len) out.merge(w.substring(at, at + len), 1, Int::plus)
            }
        }
        return out
    }

    private fun sum(counts: List<Map<String, Int>>): Map<String, Int> {
        val out = HashMap<String, Int>()
        for (c in counts) for ((g, k) in c) out.merge(g, k, Int::plus)
        return out
    }

    /** As sklearn's TfidfVectorizer(sublinear_tf=True): tf 1 + ln(c), idf ln((1 + n) / (1 + df)) + 1, l2 norm. */
    private fun weights(counts: Map<String, Int>, df: Map<String, Int>, n: Double): Map<String, Double> {
        val w = counts.mapValues { (g, c) -> (1 + ln(c.toDouble())) * (ln((1 + n) / (1 + (df[g] ?: 0))) + 1) }
        val norm = sqrt(w.values.sumOf { it * it })
        return if (norm > 0) w.mapValues { it.value / norm } else w
    }

    private fun dot(a: Map<String, Double>, b: Map<String, Double>): Double = a.entries.sumOf { (g, x) -> x * (b[g] ?: 0.0) }

    private const val WINDOW = 3
    private const val PAUSE_JOIN_MS = 2000L
    private val SPACE = Regex("""\s+""")
}
