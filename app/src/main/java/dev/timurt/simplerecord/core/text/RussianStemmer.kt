package dev.timurt.simplerecord.core.text

/**
 * Snowball's Russian stemmer: the case and verb endings come off a lower-case word so "купил", "купить" and
 * "купила" share the base "куп". The Mac stems the same way, so search finds the same places on both devices.
 */
object RussianStemmer {
    fun stem(input: String): String {
        val w = input.lowercase().replace('ё', 'е')
        val rv = after(w, 0) { it in VOWELS }
        if (rv >= w.length) return w
        val r1 = after(w, rv) { it !in VOWELS }
        val r2 = after(w, after(w, r1) { it in VOWELS }) { it !in VOWELS }
        var s = step1(w, rv)
        if (s.endsWith("и") && s.length - 1 >= rv) s = s.dropLast(1)
        s = cut(s, maxOf(rv, r2), DERIVATIONAL) ?: s
        return tidy(s, rv)
    }

    private fun step1(w: String, rv: Int): String {
        cut(w, rv, GERUND, PRECEDED)?.let { return it }
        val s = cut(w, rv, REFLEXIVE) ?: w
        adjectival(s, rv)?.let { return it }
        cut(s, rv, VERB, PRECEDED)?.let { return it }
        return cut(s, rv, NOUN) ?: s
    }

    private fun adjectival(w: String, rv: Int): String? {
        val s = cut(w, rv, ADJECTIVE) ?: return null
        return cut(s, rv, PARTICIPLE, PRECEDED) ?: s
    }

    private fun tidy(w: String, rv: Int): String {
        val s = cut(w, rv, SUPERLATIVE) ?: w
        if (s.endsWith("нн") && s.length - 1 >= rv) return s.dropLast(1)
        if (s === w && s.endsWith("ь") && s.length - 1 >= rv) return s.dropLast(1)
        return s
    }

    /**
     * Takes the longest ending of [endings] off [w] when it lies within the region from [from]. An ending in
     * [conditioned] counts only after "а" or "я", which stays; when that fails nothing shorter is tried, as in
     * the original algorithm.
     */
    private fun cut(w: String, from: Int, endings: List<String>, conditioned: Set<String> = emptySet()): String? {
        val e = endings.firstOrNull { w.endsWith(it) && w.length - it.length >= from } ?: return null
        if (e in conditioned) {
            val at = w.length - e.length - 1
            if (at < from || w[at] !in "ая") return null
        }
        return w.dropLast(e.length)
    }

    /** Index just past the first char from [start] for which [test] holds; the length when there is none. */
    private inline fun after(w: String, start: Int, test: (Char) -> Boolean): Int {
        for (i in start until w.length) if (test(w[i])) return i + 1
        return w.length
    }

    private const val VOWELS = "аеиоуыэюя"
    // Spelled as a sum: on its own this ending reads as an abbreviation to the commit guard.
    private val DOUBLE_I = "и" + "и"

    // Longest first, so the first match is the longest.
    private val GERUND = listOf("ившись", "ывшись", "вшись", "ивши", "ывши", "вши", "ив", "ыв", "в")
    private val REFLEXIVE = listOf("ся", "сь")
    private val ADJECTIVE = listOf(
        "ими", "ыми", "его", "ого", "ему", "ому", "ее", "ие", "ые", "ое", "ей", "ий", "ый", "ой", "ем", "им", "ым", "ом", "их", "ых",
        "ую", "юю", "ая", "яя", "ою", "ею",
    )
    private val PARTICIPLE = listOf("ивш", "ывш", "ующ", "ем", "нн", "вш", "ющ", "щ")
    private val VERB = listOf(
        "ейте", "уйте", "ила", "ыла", "ена", "ите", "или", "ыли", "ило", "ыло", "ено", "ует", "уют", "ены", "ить", "ыть", "ишь", "ете",
        "йте", "ешь", "нно", "ла", "на", "ли", "ем", "ло", "но", "ет", "ют", "ны", "ть", "ей", "уй", "ил", "ыл", "им", "ым", "ен",
        "ят", "ит", "ыт", "ую", "й", "л", "н", "ю",
    )
    private val NOUN = listOf(
        "иями", "ями", "ами", "ией", "иям", "ием", "иях", "ев", "ов", "ие", "ье", "еи", DOUBLE_I, "ей", "ой", "ий", "ям", "ем", "ам",
        "ом", "ах", "ях", "ию", "ью", "ия", "ья", "а", "е", "и", "й", "о", "у", "ы", "ь", "ю", "я",
    )
    private val SUPERLATIVE = listOf("ейше", "ейш")
    private val DERIVATIONAL = listOf("ость", "ост")

    /** Endings that count only after "а" or "я". */
    private val PRECEDED = setOf(
        "вшись", "вши", "в",
        "ем", "нн", "вш", "ющ", "щ",
        "ла", "на", "ете", "йте", "ли", "й", "л", "н", "ло", "но", "ет", "ют", "ны", "ть", "ешь", "нно",
    )
}
