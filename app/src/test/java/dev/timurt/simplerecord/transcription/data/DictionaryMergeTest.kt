package dev.timurt.simplerecord.transcription.data

import dev.timurt.simplerecord.transcription.data.DictionaryWord.Source
import org.junit.Assert.assertEquals
import org.junit.Test

class DictionaryMergeTest {
    private fun word(text: String, at: Long, deleted: Boolean = false) = DictionaryWord.of(text, Source.Manual, at).copy(deleted = deleted)

    @Test
    fun `later change wins on either side`() {
        val merged = DictionaryMerge.merge(listOf(word("Марина", 10), word("мансарда", 30)), listOf(word("марина", 20), word("Мансарда", 5)))
        assertEquals(listOf("мансарда" to "мансарда", "марина" to "марина"), merged.map { it.key to it.word })
    }

    @Test
    fun `deletion wins a tie but a newer addition brings the word back`() {
        val tie = DictionaryMerge.merge(listOf(word("Олег", 10)), listOf(word("Олег", 10, deleted = true)))
        assertEquals(true, tie.single().deleted)
        val back = DictionaryMerge.merge(tie, listOf(word("Олег", 11)))
        assertEquals(false, back.single().deleted)
    }

    @Test
    fun `words of each side only are kept`() {
        val merged = DictionaryMerge.merge(listOf(word("Ольга", 1)), listOf(word("Сатурн", 2)))
        assertEquals(listOf("ольга", "сатурн"), merged.map { it.key })
    }
}
