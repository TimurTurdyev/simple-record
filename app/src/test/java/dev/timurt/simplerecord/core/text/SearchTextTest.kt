package dev.timurt.simplerecord.core.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTextTest {
    @Test
    fun indexTextIsLowercasedWithoutPunctuation() {
        assertEquals("так алло еще на 15 е", SearchText.normalize("Так, алло! Ещё - на 15-е?"))
        assertEquals("елка", SearchText.normalize("Ёлка"))
        assertEquals("куп курочк и перезвон", SearchText.stems("Купи курочки и перезвони!"))
    }

    @Test
    fun everyWordByItsBaseAndTheLastAsTyped() {
        assertEquals(listOf("stems:встреч stems:завтр", "stems:встреч body:завтр*"), SearchText.queries("Встреча, завтр"))
        assertEquals(listOf("stems:куп", "body:купил*"), SearchText.queries("купил"))
        assertTrue(SearchText.queries(" ,.! ").isEmpty())
    }

    @Test
    fun aPlaceInTheTextIsFoundByAnyFormOfTheWord() {
        val terms = SearchText.terms("купил курочку")
        assertTrue(SearchText.hits("Курочки парочку возьми, я купить хотел", terms))
        assertFalse(SearchText.hits("Курочки парочку возьми", terms))
        assertTrue(SearchText.matches("курочки,", terms))
        assertFalse(SearchText.matches("парочку", terms))
        assertTrue(SearchText.matches("завтрашний", SearchText.terms("завтр")))
    }
}
