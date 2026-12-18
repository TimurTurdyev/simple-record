package dev.timurt.simplerecord.transcription.engine

/**
 * Joins two readings of the same audio: words from [plain] (it hears more of them), punctuation, capitals
 * and digits from [punct]. Both are aligned by their bare words. Where they agree the punctuated word stays;
 * where the plain model heard another word, its word takes the replaced one's punctuation and capital;
 * words only the plain model heard go in as they are; words only the punctuated one has go, their sentence
 * end moving to the word before. A number written in digits stays in digits.
 */
object WordMerge {
    fun merge(punctIn: List<Word>, plain: List<Word>): List<Word> {
        if (plain.isEmpty()) return punctIn
        if (punctIn.isEmpty()) return plain
        val punct = dashesOnWords(punctIn)
        val q = spacingAsPunct(punct, digitsInPlace(punct, plain))
        val kp = punct.map { key(it.text) }
        val kq = q.map { key(it.text) }
        val out = ArrayList<Word>()
        // A dropped word that opened a sentence hands its capital to the next word.
        var capitalNext = false
        fun add(w: Word) {
            out += if (capitalNext) w.copy(text = w.text.replaceFirstChar { it.uppercaseChar() }) else w
            capitalNext = false
        }
        for (op in align(kp, kq)) {
            when (op) {
                is Op.Same -> add(punct[op.i])
                is Op.Swap -> {
                    val p = punct[op.i].text
                    var w = q[op.j].text + trail(p)
                    if (p.firstOrNull()?.isUpperCase() == true) w = w.replaceFirstChar { it.uppercaseChar() }
                    add(Word(q[op.j].startMs, w, bare(p)))
                }
                is Op.Extra -> add(q[op.j].copy(alt = ""))
                is Op.Missing -> {
                    if (punct[op.i].text.firstOrNull()?.isUpperCase() == true) capitalNext = true
                    val end = trail(punct[op.i].text)
                    val last = out.lastOrNull()
                    if (end.isNotEmpty() && last != null && trail(last.text).isEmpty()) out[out.lastIndex] = last.copy(text = last.text + end)
                }
            }
        }
        return out
    }

    /** "4200" read as "четыре тысячи двести": the spelled-out words in its time become the number itself. */
    private fun digitsInPlace(punct: List<Word>, plain: List<Word>): List<Word> {
        val out = plain.toMutableList()
        punct.forEachIndexed { i, p ->
            if (p.text.none(Char::isDigit)) return@forEachIndexed
            val from = p.startMs - NUMBER_SLACK_MS
            val to = punct.getOrNull(i + 1)?.startMs ?: Long.MAX_VALUE
            val idx = out.indices.filter { out[it].startMs in from until to && NUMERAL.containsMatchIn(key(out[it].text)) }.toMutableList()
            // "50%" read as "пятьдесят процентов": the word for the sign belongs to the number too.
            if ('%' in p.text) {
                val after = (idx.lastOrNull() ?: -1) + 1
                if (after in out.indices && key(out[after].text).startsWith("процент")) idx += after
            }
            if (idx.isEmpty()) return@forEachIndexed
            val first = idx.first()
            out[first] = Word(out[first].startMs, p.text)
            idx.drop(1).reversed().forEach(out::removeAt)
        }
        return out
    }

    /**
     * "ввиду" and "в виду", "также" and "так же" are one reading spelled two ways: the punctuated build
     * spells better, so the plain words take its split or joined form.
     */
    private fun spacingAsPunct(punct: List<Word>, plain: List<Word>): List<Word> {
        val out = ArrayList<Word>()
        var j = 0
        while (j < plain.size) {
            val i = punct.indices.minByOrNull { kotlin.math.abs(punct[it].startMs - plain[j].startMs) }
                ?.takeIf { kotlin.math.abs(punct[it].startMs - plain[j].startMs) <= SPACING_SLACK_MS }
            if (i != null) {
                val p = key(punct[i].text)
                val q = key(plain[j].text)
                // One plain word spelled as several punctuated ones: "ввиду" / "в виду".
                val split = (2..MAX_PARTS).firstOrNull { n ->
                    i + n <= punct.size && (i until i + n).joinToString("") { key(punct[it].text) } == q
                }
                if (p != q && split != null) {
                    for (k in i until i + split) out += Word(punct[k].startMs, key(punct[k].text))
                    j++
                    continue
                }
                // Several plain words spelled as one punctuated: "также" / "так же", "да-да-да" / "да да да".
                val join = (2..MAX_PARTS).firstOrNull { n ->
                    j + n <= plain.size && (j until j + n).joinToString("") { key(plain[it].text) } == p
                }
                if (p != q && join != null) {
                    out += Word(plain[j].startMs, p)
                    j += join
                    continue
                }
            }
            out += plain[j]
            j++
        }
        return out
    }

    /** A dash that opens a reply comes as a word of its own; it belongs to the word after it. */
    private fun dashesOnWords(words: List<Word>): List<Word> {
        val out = ArrayList<Word>()
        var lead = ""
        for (w in words) {
            if (key(w.text).isEmpty()) {
                lead += w.text + " "
                continue
            }
            out += if (lead.isEmpty()) w else w.copy(text = lead + w.text)
            lead = ""
        }
        if (lead.isNotEmpty() && out.isNotEmpty()) out[out.lastIndex] = out.last().copy(text = out.last().text + " " + lead.trim())
        return out
    }

    fun key(text: String): String = text.lowercase().replace('ё', 'е').filter { it.isLetterOrDigit() }

    private fun trail(text: String): String = text.takeLastWhile { !it.isLetterOrDigit() }

    private fun bare(text: String): String = text.trim { !it.isLetterOrDigit() }

    private sealed interface Op {
        data class Same(val i: Int) : Op
        data class Swap(val i: Int, val j: Int) : Op
        data class Missing(val i: Int) : Op
        data class Extra(val j: Int) : Op
    }

    /** Levenshtein over words, then the path back from the end. */
    private fun align(a: List<String>, b: List<String>): List<Op> {
        val d = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in 0..a.size) d[i][0] = i
        for (j in 0..b.size) d[0][j] = j
        for (i in 1..a.size) for (j in 1..b.size) {
            val c = if (a[i - 1] == b[j - 1]) 0 else 1
            d[i][j] = minOf(d[i - 1][j - 1] + c, d[i - 1][j] + 1, d[i][j - 1] + 1)
        }
        val ops = ArrayList<Op>()
        var i = a.size
        var j = b.size
        while (i > 0 || j > 0) {
            if (i > 0 && j > 0 && d[i][j] == d[i - 1][j - 1] + (if (a[i - 1] == b[j - 1]) 0 else 1)) {
                ops += if (a[i - 1] == b[j - 1]) Op.Same(i - 1) else Op.Swap(i - 1, j - 1)
                i--
                j--
            } else if (i > 0 && d[i][j] == d[i - 1][j] + 1) {
                ops += Op.Missing(i - 1)
                i--
            } else {
                ops += Op.Extra(j - 1)
                j--
            }
        }
        return ops.reversed()
    }

    private const val NUMBER_SLACK_MS = 300L
    private const val SPACING_SLACK_MS = 400L
    private const val MAX_PARTS = 4
    private val NUMERAL = Regex(
        "^(ноль|нол|нул|од(ин|на|но|ном|ной|ного|ному)|дв[аеуо]|двух|двум|двадцат|двест|двухсот|тр[иеё]|трех|трем|тридцат|трист|трехсот|" +
            "четыр|четвер|сорок|пят|шест|сем|восем|девят|девяност|десят|сто|ста|сот|тысяч|миллион|миллиард|полтор|перв|втор|трет)",
    )
}
