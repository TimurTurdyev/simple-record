package dev.timurt.simplerecord.tasks

import dev.timurt.simplerecord.core.model.Task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class OwnTasksTest {
    private fun task(changed: Map<String, Long>, items: List<Task.Item> = emptyList(), what: String = "Купить", body: String = "", done: Boolean = false, deleted: Boolean = false) =
        Task(
            "own:a", Task.OWN, Task.Source.Own, null, what, null, null, null, done = done, deleted = deleted, dateMs = 100,
            state = Task.State.Accepted, dir = Task.Dir.Mine, items = items, body = body, changed = changed,
        )

    @Test
    fun changesOfDifferentFieldsOnBothSidesStay() {
        val phone = task(mapOf(Task.FIELD_BODY to 20), body = "к пятнице")
        val mac = task(mapOf(Task.FIELD_DONE to 30, Task.FIELD_BODY to 10), body = "старое", done = true)
        val merged = OwnTasks.merge(phone, mac)
        assertEquals("к пятнице", merged.task.body)
        assertTrue(merged.task.done)
        // The Mac has not got the text yet.
        assertTrue(merged.pending)
        assertFalse(OwnTasks.merge(merged.task, merged.task).pending)
    }

    @Test
    fun atTheSameTimeDeletionWinsAndOtherwiseTheMac() {
        val phone = task(mapOf(Task.FIELD_DELETED to 50, Task.FIELD_TITLE to 50), what = "Мой", deleted = true)
        val mac = task(mapOf(Task.FIELD_DELETED to 50, Task.FIELD_TITLE to 50), what = "С Мака")
        val merged = OwnTasks.merge(phone, mac).task
        assertTrue(merged.deleted)
        assertEquals("С Мака", merged.what)
    }

    @Test
    fun itemsMergeByIdInTheOrderOfTheLaterList() {
        val milk = Task.Item(0, "Молоко", false, "m", 10)
        val bread = Task.Item(1, "Хлеб", false, "b", 10)
        val phone = task(mapOf(Task.FIELD_ITEMS to 40), listOf(milk.copy(done = true, updatedMs = 40), bread))
        val eggs = Task.Item(0, "Яйца", false, "e", 60)
        val mac = task(mapOf(Task.FIELD_ITEMS to 60), listOf(eggs, bread.copy(index = 1), milk.copy(index = 2, deleted = false)))
        val items = OwnTasks.merge(phone, mac).task.items
        assertEquals(listOf("e", "b", "m"), items.map { it.id })
        assertTrue(items.first { it.id == "m" }.done)
    }

    @Test
    fun jsonKeepsWhatTheMacReads() {
        val t = task(mapOf(Task.FIELD_DUE to 70), listOf(Task.Item(0, "Хлеб", true, "b", 70)))
            .copy(dueDate = LocalDate.of(2026, 10, 27), dueTime = LocalTime.of(9, 5), who = "Мария", numbers = listOf("+79990001122"), topic = "t1")
        val json = OwnTasks.toJson(t)
        assertEquals("a", json.getString("id"))
        assertEquals("09:05", json.getString("due_time"))
        val back = OwnTasks.fromJson(json)
        assertEquals(t.id, back.id)
        assertEquals(t.dueDate, back.dueDate)
        assertEquals(t.dueTime, back.dueTime)
        assertEquals(t.who, back.who)
        assertEquals(t.numbers, back.numbers)
        assertEquals(t.topic, back.topic)
        assertEquals(t.items, back.items)
        assertEquals(t.changed, back.changed)
    }
}
