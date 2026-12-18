package dev.timurt.simplerecord.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TopicTest {
    private val olegHere = Topic.Person("Олег", listOf("+7 900 000-11-22"), updatedMs = 10)
    private val olegMac = Topic.Person("Олег Кузнецов", listOf("89000001122"), updatedMs = 20)

    @Test
    fun `the same person by any common number, otherwise by name`() {
        assertTrue(olegHere.same(olegMac))
        assertTrue(Topic.Person("мария", emptyList()).same(Topic.Person("Мария ", listOf("+79000003344"))))
        assertFalse(Topic.Person("Мария", listOf("+79000003344")).same(Topic.Person("Мария Иванова", listOf("+79990000000"))))
        assertFalse(Topic.Person("Сергей", listOf("+79000003344")).same(Topic.Person("Сергей", listOf("+79990000000"))))
        // Namesakes: two full names only whole, a single name by the first word.
        assertFalse(Topic.Person("Мария Иванова").same(Topic.Person("Мария (работа)")))
        assertTrue(Topic.Person("мария").same(Topic.Person("Мария  Иванова", listOf("+79000003344"))))
        assertEquals(1, olegHere.merge(olegMac).numbers.size)
        assertEquals(2, olegHere.merge(olegMac.copy(numbers = listOf("+79990000000"), name = "Олег")).numbers.size)
    }

    @Test
    fun `the later version of a topic wins as a whole, a deletion on a tie`() {
        val mine = Topic("t-1", "Дача", listOf(olegHere), updatedMs = 100, pending = true)
        val older = Topic("t-1", "Дача и баня", listOf(olegMac), updatedMs = 50)
        val kept = mine.merge(older)
        assertEquals("Дача", kept.name)
        assertTrue(kept.pending)
        assertEquals(listOf("Олег Кузнецов"), kept.people.map { it.name })

        val newer = older.copy(updatedMs = 200, archived = true)
        val taken = mine.merge(newer)
        assertEquals("Дача и баня", taken.name)
        assertTrue(taken.archived)
        assertFalse(taken.pending)

        val tie = Topic("t-1", "Дача", updatedMs = 100, deleted = true)
        assertTrue(mine.merge(tie).deleted)
        assertFalse(tie.copy(deleted = false).merge(mine.copy(pending = false)).deleted)
    }

    @Test
    fun `people merge one by one and keep both lists`() {
        val maria = Topic.Person("Мария", listOf("+79000003344"), updatedMs = 5)
        val gone = olegMac.copy(deleted = true, updatedMs = 10)
        val merged = Topic.mergePeople(listOf(olegHere, maria), listOf(gone, Topic.Person("Никита", emptyList(), updatedMs = 1)))
        assertEquals(listOf("Олег Кузнецов", "Мария", "Никита"), merged.map { it.name })
        assertTrue(merged[0].deleted)
    }

    @Test
    fun `a placement not sent yet outlives a later change of the record on the Mac`() {
        val mine = RecordTopic("memo.ogg", "t-1", null, updatedMs = 100, pending = true)
        val kept = RecordTopic.fromMac(mine, "memo.ogg", null, "t-2", 200)!!
        assertEquals("t-1", kept.topic)
        assertTrue(kept.pending)
        assertEquals(null, RecordTopic.fromMac(mine.copy(pending = false), "memo.ogg", null, null, 200)?.topic)
        assertEquals("", RecordTopic.fromMac(mine.copy(pending = false, suggested = ""), "memo.ogg", null, "t-2", 200)?.suggested)
        assertEquals(null, RecordTopic.fromMac(null, "memo.ogg", null, null, 200))
    }

    @Test
    fun `a record put on a topic brings its people, but not back someone taken off`() {
        val topic = Topic("t-1", "Дача", listOf(olegHere.copy(deleted = true), Topic.Person("Мария", emptyList())))
        val joined = topic.withPeople(listOf(olegMac, Topic.Person("Мария", listOf("+79000003344")), Topic.Person("Петр", listOf("+79000005566")), Topic.Person("", emptyList())), now = 50)!!
        assertTrue(joined.people[0].deleted)
        assertEquals(listOf("+79000003344"), joined.people[1].numbers)
        assertEquals("Петр", joined.people[2].name)
        assertEquals(3, joined.people.size)
        assertEquals(null, joined.withPeople(listOf(olegMac, Topic.Person("Петр", listOf("89000005566"))), now = 60))
    }

    @Test
    fun `a number proposes the one living topic it is on, never a guess between several`() {
        val dacha = Topic("t-1", "Дача", listOf(olegHere))
        assertEquals("t-1", Topic.byNumber(listOf(dacha), "89000001122")?.id)
        assertEquals(null, Topic.byNumber(listOf(dacha, dacha.copy(id = "t-2")), "89000001122"))
        assertEquals("t-1", Topic.byNumber(listOf(dacha, dacha.copy(id = "t-2", archived = true)), "89000001122")?.id)
        assertEquals(null, Topic.byNumber(listOf(dacha.copy(people = listOf(olegHere.copy(deleted = true)))), "89000001122"))
        assertEquals(null, Topic.byNumber(listOf(dacha), null))
    }

    @Test
    fun `json round trip`() {
        val t = Topic("t-abc", "Сайт", listOf(olegHere), archived = true, updatedMs = 7)
        val back = Topic.parse(t.toJson())!!
        assertEquals(t.copy(pending = false), back)
        assertTrue(Topic.newId().matches(Regex("t-[0-9a-f]{12}")))
    }
}
