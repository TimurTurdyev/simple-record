package dev.timurt.simplerecord.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QuotesTest {
    private fun line(vararg w: Pair<Long, String>) = Quotes.Line(w.minOf { it.first }, w.map { Quotes.Piece(it.first, it.second) })

    @Test
    fun `the words a few seconds around the moment, each side's line kept whole`() {
        val me = line(9_000L to "Я", 9_500L to "пришлю", 10_000L to "смету", 11_000L to "завтра.")
        val them = line(9_200L to "Ага,", 10_500L to "хорошо.")
        val far = line(1_000L to "Привет.", 30_000L to "Пока.")
        assertEquals("Я пришлю смету завтра. Ага, хорошо.", Quotes.around(listOf(them, far, me), 10_000))
    }

    @Test
    fun `a moment in a long pause takes the last line before it, an empty talk has none`() {
        val lines = listOf(line(0L to "Начнём с фундамента."), line(60_000L to "Дальше сами."))
        assertEquals("Начнём с фундамента.", Quotes.around(lines, 40_000))
        assertNull(Quotes.around(emptyList(), 5_000))
    }
}
