package dev.timurt.simplerecord.transcription.engine

/**
 * Words to listen for in one recording: names and terms the model would otherwise spell by ear.
 * The model's tokens are Russian letters, so a word goes in as it is written; a stem covers its case forms.
 */
object Hotwords {
    /** Lower case with е for ё: the model has no ё, and the Mac keys its dictionary the same way. */
    fun normalize(word: String): String = word.lowercase().replace('ё', 'е')

    /**
     * Base shared by the case forms of a word, agreed with the Mac so both devices boost the same:
     * longer than 6 letters - the first 5; otherwise without a final vowel, й or ь when 4 letters remain.
     */
    fun stem(word: String): String {
        val w = normalize(word)
        if (w.length > 6) return w.take(5)
        val cut = w.dropLast(1)
        return if (w.lastOrNull()?.let { it in ENDINGS } == true && cut.length >= MIN_LETTERS) cut else w
    }

    /**
     * Stems of the words in [phrases], plus [stems] made elsewhere, that the model can spell, in the form a
     * recognizer stream takes them.
     */
    fun join(phrases: Collection<String>, stems: Collection<String> = emptyList()): String =
        (phrases.asSequence().flatMap { it.split(SEPARATORS) }.map(::normalize).filter(::spellable).map(::stem) + stems.asSequence().map(::normalize))
            .filter(::spellable)
            .distinct()
            .joinToString("/")

    /** The model writes Russian letters only, and a short stem would pull too many words towards it. */
    fun spellable(word: String): Boolean = normalize(word).let { w -> w.length >= MIN_LETTERS && w.all { it in 'а'..'я' } }

    private const val ENDINGS = "аеиоуыэюяйь"
    // A shorter prefix matches the start of too many words and pulls them towards the name.
    private const val MIN_LETTERS = 4
    private val SEPARATORS = Regex("[^\\p{L}]+")
}
