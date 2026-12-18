package dev.timurt.simplerecord.transcription.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class HotwordsTest {
    @Test
    fun `stems follow the rule agreed with the Mac`() {
        assertEquals("ольг", Hotwords.stem("Ольга"))
        assertEquals("марин", Hotwords.stem("Марина"))
        assertEquals("саша", Hotwords.stem("Саша"))
        assertEquals("тимур", Hotwords.stem("Тимур"))
        assertEquals("влади", Hotwords.stem("Владислав"))
        assertEquals("андре", Hotwords.stem("Андрей"))
        assertEquals("артем", Hotwords.stem("Артём"))
    }

    @Test
    fun `only words the model can spell go in, once each`() {
        assertEquals("анна/смирн/петр", Hotwords.join(listOf("Анна Смирнова", "анна", "Bob", "Ян", "Смирнова-2", "Пётр")))
    }
}
