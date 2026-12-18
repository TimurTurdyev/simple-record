package dev.timurt.simplerecord.core.text

import org.junit.Assert.assertEquals
import org.junit.Test

/** Expected bases worked out by hand from the Snowball description; the Mac's port is checked against the same list. */
class RussianStemmerTest {
    @Test
    fun `case and verb endings come off`() {
        val expected = mapOf(
            "пользователями" to "пользовател",
            "красивая" to "красив",
            "бегала" to "бега",
            "купить" to "куп",
            "купил" to "куп",
            "купила" to "куп",
            "куплю" to "купл",
            "олегу" to "олег",
            "олега" to "олег",
            "олег" to "олег",
            "подменного" to "подмен",
            "подменный" to "подмен",
            "фонда" to "фонд",
            "возможность" to "возможн",
            "удобство" to "удобств",
            "ёлка" to "елк",
            "сделаешь" to "сдела",
            "перезвоню" to "перезвон",
            "курочки" to "курочк",
            "участниками" to "участник",
            "договорились" to "договор",
            "встретиться" to "встрет",
            "сделав" to "сдела",
            "увидев" to "увид",
            "гарантийный" to "гарантийн",
            "гарантия" to "гарант",
            "сильнейший" to "сильн",
            "ванна" to "ван",
            "Склады" to "склад",
            "складскую" to "складск",
            "и" to "и",
            "в" to "в",
            "15" to "15",
        )
        for ((word, base) in expected) assertEquals(word, base, RussianStemmer.stem(word))
    }
}
