package dev.timurt.simplerecord.library.labels

import dev.timurt.simplerecord.core.text.SearchText

/** Why a call looks like spam; [reasons] are the phrases that matched, shown to the user. */
data class SpamVerdict(val spam: Boolean, val score: Int, val reasons: List<String>)

/**
 * Robocalls and ads by what was said. Explainable on purpose: a call is only hidden, never deleted at once,
 * and the user sees which phrases tipped it. A contact is never spam.
 */
object SpamRules {
    private val strong = listOf(
        "одобрен кредит", "предварительно одобрен", "одобрена заявка", "кредитный лимит",
        "служба безопасности", "безопасности банка", "подозрительная операция", "карта заблокирована",
        "автоматический звонок", "автоинформатор", "голосовой помощник", "виртуальный помощник",
        "нажмите 1", "нажмите один", "нажмите цифру", "оставайтесь на линии", "соединяю с оператором",
        "специальное предложение", "выгодное предложение", "персональное предложение", "бесплатная консультация",
        "вы выиграли", "розыгрыш", "социологический опрос", "проводим опрос", "ваш номер выбран",
        "бесплатный осмотр", "бесплатная диагностика", "положена компенсация", "инвестиционный", "пассивный доход",
    )
    private val weak = listOf(
        "кредит", "займ", "банк", "акция", "скидка", "предложение", "тариф", "подключить",
        "консультация", "клиника", "опрос", "бесплатно", "выгодно", "инвестиции", "брокер",
    )
    private const val STRONG = 3
    private const val WEAK = 1
    private const val UNKNOWN_NUMBER = 1
    private const val SHORT_CALL = 1
    private const val SHORT_CALL_MS = 90_000L
    private const val THRESHOLD = 4

    fun judge(text: String, inContacts: Boolean, callMs: Long): SpamVerdict {
        if (inContacts) return SpamVerdict(false, 0, emptyList())
        val body = " ${SearchText.normalize(text)} "
        val strongFound = find(body, strong)
        val strongHits = firstOfOverlapping(strongFound)
        // A weak word inside any strong phrase is the same words, not new evidence.
        val weakHits = find(body, weak).filter { w -> strongFound.none { w.first >= it.first && w.second <= it.second } }.map { it.third }
        var score = strongHits.size * STRONG + weakHits.size * WEAK + UNKNOWN_NUMBER
        if (callMs in 1 until SHORT_CALL_MS) score += SHORT_CALL
        val spam = score >= THRESHOLD && (strongHits.isNotEmpty() || weakHits.size >= 2)
        return SpamVerdict(spam, score, (strongHits + weakHits).take(3))
    }

    /** Enough to delete without asking: at least two different strong phrases, not just "служба безопасности". */
    fun confident(reasons: List<String>): Boolean = reasons.count { it in strong } >= 2

    /** First occurrence of each phrase as (start, end, phrase), in the order they were said. */
    private fun find(body: String, phrases: List<String>): List<Triple<Int, Int, String>> =
        phrases.mapNotNull { p ->
            val at = body.indexOf(" $p ")
            if (at < 0) null else Triple(at, at + p.length + 1, p)
        }.sortedBy { it.first }

    /** A phrase overlapping an earlier match is the same place in the call, not a new hit. */
    private fun firstOfOverlapping(found: List<Triple<Int, Int, String>>): List<String> {
        val kept = ArrayList<Triple<Int, Int, String>>()
        for (hit in found) if (kept.none { hit.first < it.second }) kept += hit
        return kept.map { it.third }
    }
}
