package dev.timurt.simplerecord.transcription

import dev.timurt.simplerecord.transcription.engine.Word
import dev.timurt.simplerecord.transcription.engine.WordMerge
import org.junit.Assert.assertEquals
import org.junit.Test

class WordMergeTest {
    private fun words(vararg pairs: Pair<Long, String>) = pairs.map { Word(it.first, it.second) }
    private fun text(w: List<Word>) = w.joinToString(" ") { it.text }

    @Test
    fun keepsPunctuationWhereBothAgree() {
        val punct = words(0L to "Да,", 300L to "всё", 600L to "верно.")
        val plain = words(0L to "да", 300L to "все", 600L to "верно")
        assertEquals("Да, всё верно.", text(WordMerge.merge(punct, plain)))
    }

    @Test
    fun takesTheWordThePlainModelHeardWithThePunctuation() {
        // The punctuated build missed "не": a meaning-changing word.
        val punct = words(0L to "Доставка", 600L to "попадает?")
        val plain = words(0L to "доставка", 500L to "не", 700L to "попадает")
        assertEquals("Доставка не попадает?", text(WordMerge.merge(punct, plain)))
    }

    @Test
    fun replacedWordKeepsCapitalAndTrailingMark() {
        val punct = words(0L to "Доставки", 600L to "попадает.")
        val plain = words(0L to "доставка", 600L to "попадает")
        assertEquals("Доставка попадает.", text(WordMerge.merge(punct, plain)))
    }

    @Test
    fun wordOnlyThePunctuatedOneHasGoesAndItsSentenceEndMoves() {
        val punct = words(0L to "Делаем", 400L to "ветвление.")
        val plain = words(0L to "делаем")
        assertEquals("Делаем.", text(WordMerge.merge(punct, plain)))
    }

    @Test
    fun numbersStayInDigits() {
        val punct = words(0L to "Цена", 400L to "4200", 1500L to "рублей.")
        val plain = words(0L to "цена", 400L to "четыре", 700L to "тысячи", 1000L to "двести", 1500L to "рублей")
        assertEquals("Цена 4200 рублей.", text(WordMerge.merge(punct, plain)))
    }

    @Test
    fun droppedSentenceStartHandsOverItsCapital() {
        val punct = words(0L to "Ну,", 300L to "да.")
        val plain = words(300L to "да")
        assertEquals("Да.", text(WordMerge.merge(punct, plain)))
    }

    @Test
    fun percentStaysOneWord() {
        val punct = words(0L to "Скидка", 500L to "50%.")
        val plain = words(0L to "скидка", 500L to "пятьдесят", 900L to "процентов")
        assertEquals("Скидка 50%.", text(WordMerge.merge(punct, plain)))
    }

    @Test
    fun splitOrJoinedSpellingFollowsThePunctuatedBuild() {
        val punct = words(0L to "Имей", 300L to "в", 450L to "виду,", 900L to "так", 1100L to "же", 1300L to "работает.")
        val plain = words(0L to "имей", 300L to "ввиду", 900L to "также", 1300L to "работает")
        assertEquals("Имей в виду, так же работает.", text(WordMerge.merge(punct, plain)))
    }

    @Test
    fun dashOfAReplyStaysWithItsWord() {
        // From a real call: the dash came apart and "да-да-да" met "да да да".
        val punct = words(4_000L to "—", 4_000L to "Да-да-да.")
        val plain = words(4_000L to "да", 4_200L to "да", 4_400L to "да")
        assertEquals("— Да-да-да.", text(WordMerge.merge(punct, plain)))
    }
}
