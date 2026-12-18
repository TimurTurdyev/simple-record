package dev.timurt.simplerecord.core.text

/**
 * Text as stored in the FTS index and as typed in search. The built-in FTS4 tokenizer folds only
 * ASCII case and treats any non-ASCII char as part of a word, so we lowercase, fold "ё" and keep only letters and digits.
 * Next to the words the index keeps their bases, so a search for "купил" finds "купить" too.
 */
object SearchText {
    fun normalize(text: String): String {
        val out = StringBuilder(text.length)
        var space = true
        for (c in text.lowercase()) {
            val ch = if (c == 'ё') 'е' else c
            if (ch.isLetterOrDigit()) {
                out.append(ch)
                space = false
            } else if (!space) {
                out.append(' ')
                space = true
            }
        }
        return out.trimEnd().toString()
    }

    /** The bases of the words of [text], in the same order, for the index. */
    fun stems(text: String): String = words(text).joinToString(" ", transform = RussianStemmer::stem)

    /** A word of a search: as typed and by its base; the last one may be the start of a longer word. */
    data class Term(val word: String, val stem: String, val prefix: Boolean)

    fun terms(input: String): List<Term> {
        val words = words(input)
        return words.mapIndexed { i, w -> Term(w, RussianStemmer.stem(w), i == words.lastIndex) }
    }

    /**
     * FTS MATCH expressions whose results together are the search: every word by its base, and the last one
     * instead as typed, as a prefix. Two expressions because FTS4 builds differ on how OR binds. Empty when
     * nothing to search.
     */
    fun queries(input: String): List<String> {
        val terms = terms(input)
        if (terms.isEmpty()) return emptyList()
        val byStem = terms.joinToString(" ") { "stems:${it.stem}" }
        val typed = terms.joinToString(" ") { if (it.prefix) "body:${it.word}*" else "stems:${it.stem}" }
        return listOf(byStem, typed)
    }

    /** Whether [word], as it appears in the text, is one of [terms]. */
    fun matches(word: String, terms: List<Term>): Boolean =
        words(word).any { w -> terms.any { it.stem == RussianStemmer.stem(w) || it.prefix && w.startsWith(it.word) } }

    /** Whether every term is somewhere in [text]. */
    fun hits(text: String, terms: List<Term>): Boolean {
        if (terms.isEmpty()) return false
        val found = words(text).map { w -> w to RussianStemmer.stem(w) }
        return terms.all { t -> found.any { (w, s) -> s == t.stem || t.prefix && w.startsWith(t.word) } }
    }

    private fun words(text: String): List<String> = normalize(text).split(' ').filter { it.isNotEmpty() }
}
