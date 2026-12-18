package dev.timurt.simplerecord.tasks

/**
 * Splits a task that is a list into its items: "купить по списку: яйца, хлеб, макароны, мясо" gives four.
 * A task that is not a list gives none, so it stays one line.
 */
object Checklist {
    fun items(text: String): List<String> {
        val body = when {
            ':' in text -> text.substringAfter(':')
            else -> LEAD.find(text)?.let { text.substring(it.range.last + 1) } ?: return emptyList()
        }
        val parts = body.split(SEPARATORS).map { it.trim().trim('.', '!', '?', '"', ' ') }.filter { it.isNotEmpty() }
        if (parts.size < MIN_ITEMS || parts.any { it.split(' ').size > MAX_WORDS }) return emptyList()
        return parts.distinctBy { it.lowercase() }.map { it.replaceFirstChar(Char::uppercaseChar) }
    }

    /** What a list is for, without the items: "купить яйца, хлеб и мясо" gives "Купить"; null when [text] is no list. */
    fun head(text: String): String? {
        if (items(text).isEmpty()) return null
        val head = if (':' in text) text.substringBefore(':') else LEAD.find(text)?.value.orEmpty()
        return head.trim().removeSuffix("по списку").trim().takeIf { it.isNotEmpty() }?.replaceFirstChar(Char::uppercaseChar)
    }

    // A buying or bringing verb starts a list without a colon: "купить хлеб, яйца и молоко".
    private val LEAD = Regex("^\\s*(?:купить|взять|захватить|заказать|привезти|принести|докупить)(?:\\s+по\\s+списку)?\\s+", RegexOption.IGNORE_CASE)
    private val SEPARATORS = Regex(",|;|\\s+и\\s+")
    private const val MIN_ITEMS = 2
    // Longer pieces are clauses of a sentence, not things on a list.
    private const val MAX_WORDS = 4
}
