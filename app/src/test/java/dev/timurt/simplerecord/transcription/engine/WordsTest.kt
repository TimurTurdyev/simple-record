package dev.timurt.simplerecord.transcription.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class WordsTest {
    @Test
    fun piecesJoinIntoWordsWithPunctuation() {
        // Real output of GigaAM v3 RNNT with punctuation on "Так, алло, раз. Слышно меня?"
        val tokens = arrayOf(" Так", ",", " ", "ал", "ло", ",", " раз", ".", " С", "лы", "ш", "но", " меня", "?")
        val times = floatArrayOf(1.28f, 1.4f, 1.52f, 1.56f, 1.64f, 1.76f, 1.88f, 2.04f, 2.56f, 2.64f, 2.72f, 2.8f, 2.92f, 3.24f)
        val words = Words.assemble(tokens, times, offsetMs = 10_000)
        assertEquals(listOf("Так,", "алло,", "раз.", "Слышно", "меня?"), words.map { it.text })
        assertEquals(listOf(11_280L, 11_560L, 11_880L, 12_560L, 12_920L), words.map { it.startMs })
    }

    @Test
    fun firstPieceWithoutSpaceStartsAWord() {
        assertEquals(listOf(Word(0, "да.")), Words.assemble(arrayOf("да", "."), floatArrayOf(0f, 0.1f), 0))
    }

    @Test
    fun encodedWordsRoundTrip() {
        val words = listOf(Word(0, "Алло,"), Word(1520, "слышно?"))
        assertEquals(words, Words.decode(Words.encode(words)))
    }

    @Test
    fun chunkSplitsIntoLinesAtPausesAndLongSentences() {
        val words = listOf(
            Word(0, "Алло,"), Word(400, "слышно?"),
            Word(3000, "Да,"), Word(3300, "слышу."),
            Word(3700, "Давай"), Word(4000, "по"), Word(4300, "работе."), Word(12_500, "Ну"), Word(12_800, "вот."),
        )
        val lines = Words.lines(words, endMs = 13_500, pauseMs = 1_200, longMs = 8_000)
        assertEquals(listOf("Алло, слышно?", "Да, слышу. Давай по работе.", "Ну вот."), lines.map { it.text })
        assertEquals(listOf(0L, 3000L, 12_500L), lines.map { it.startMs })
        assertEquals(13_500L, lines.last().endMs)
    }
}
