package dev.timurt.simplerecord.tasks

import org.junit.Assert.assertEquals
import org.junit.Test

class ChecklistTest {
    @Test
    fun `a list after a colon or a buying verb splits, repeats go`() {
        assertEquals(listOf("Яйца", "Хлеб", "Макароны", "Мясо"), Checklist.items("Купить по списку: яйца, хлеб, макароны, яйца, мясо."))
        assertEquals(listOf("Хлеб", "Молоко", "Сыр"), Checklist.items("купить хлеб, молоко и сыр"))
    }

    @Test
    fun `a plain task is not a list`() {
        assertEquals(emptyList<String>(), Checklist.items("Повесить полку в коридоре"))
        assertEquals(emptyList<String>(), Checklist.items("Купить мясо"))
        assertEquals(emptyList<String>(), Checklist.items("Переслать фото: Петя снимает вертикальные, а потом ещё горизонтальные для альбома"))
    }
}
