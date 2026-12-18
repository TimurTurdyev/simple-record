package dev.timurt.simplerecord.macsync

import dev.timurt.simplerecord.core.model.Task
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MacRecordTest {
    @Test
    fun `a record keeps the phone's file name, a deleted one is none`() {
        val fromPhone = JSONObject("""{"id": "a1", "kind": "call", "file": "2026-10-22_10-23-20_in_+79000001122.m4a", "recorded_ms": 1, "updated_ms": 2}""")
        val deleted = JSONObject("""{"id": "a2", "status": "deleted", "updated_ms": 3, "deleted": true}""")
        val meeting = JSONObject(
            """{"id": "a3", "title": "Созвон", "kind": "meeting", "file": null, "recorded_ms": 1000, "updated_ms": 2000, "duration": 61.5,
               "people": [{"name": "Олег", "numbers": ["+7 900 000-11-22"]}, {"name": "", "numbers": ["89990001234"]}], "deleted": false}""",
        )
        assertEquals("2026-10-22_10-23-20_in_+79000001122.m4a", MacRecord.parse(fromPhone)!!.file)
        assertNull(MacRecord.parse(deleted))
        val r = MacRecord.parse(meeting)!!
        assertNull(r.file)
        assertEquals(61_500L, r.durationMs)
        assertEquals(listOf("Олег", ""), r.people.map { it.name })
        assertEquals(listOf("89990001234"), r.people[1].numbers)
    }

    @Test
    fun `an older Mac that does not say where a record came from shows only meetings as its own`() {
        assertNotNull(MacRecord.parse(JSONObject("""{"id": "c", "kind": "call"}"""))!!.file)
        assertNull(MacRecord.parse(JSONObject("""{"id": "m", "kind": "meeting"}"""))!!.file)
    }

    @Test
    fun `an opened record keeps its text in seconds as milliseconds and its promises`() {
        val json = """{"id": "a3", "title": "Созвон", "kind": "meeting", "recorded_ms": 1000, "duration": 10, "summary": "## Итог",
            "segments": [{"start": 1.25, "end": 3.5, "speaker": "я", "text": "Скину завтра"}],
            "promises": [{"id": "p1", "who": "я", "what": "Скинуть смету", "done": false, "updated_ms": 5, "dir": "mine", "state": "suggested", "doubt": true,
                "done_hint": {"record": "b2", "at_ms": 1500, "quote": "смету скинул"}}],
            "audio": [{"size": 12345, "type": "audio/mp4"}, {"size": 10, "type": "audio/mp4"}], "work": {"review": "running", "summary": "done"}}"""
        val d = MacRecordDetail.parse(json)!!
        assertEquals(setOf("review"), d.work)
        assertEquals(1_250L, d.segments[0].startMs)
        assertEquals(3_500L, d.segments[0].endMs)
        assertEquals("Скинуть смету", d.promises.single().what)
        assertEquals("mine", d.promises.single().dir)
        assertTrue(d.promises.single().doubt)
        val hint = d.promises.single().doneHint!!
        assertEquals(Task.DoneHint("b2", 1_500L, "смету скинул"), hint)
        // Kept in the phone's database as the same JSON.
        assertEquals(hint, Task.DoneHint.parse(hint.toJson()))
        assertNull(Task.DoneHint.parse(JSONObject("""{"record": "b2", "quote": ""}""")))
        assertEquals(listOf(12_345L, 10L), d.audioParts)
        assertEquals(emptyList<Long>(), MacRecordDetail.parse(json.replace(Regex("\"audio\": \\[.*]"), "\"audio\": []"))!!.audioParts)
        assertEquals(listOf(7L), MacRecordDetail.parse(json.replace(Regex("\"audio\": \\[.*]"), "\"audio\": {\"size\": 7}"))!!.audioParts)
    }

    @Test
    fun `a summary part is its lines without list marks, an empty part is none`() {
        val summary = "## Коротко\nСмета и сроки.\n\n## Договорились\n- Смету шлём до пятницы.\n* **Монтаж** с 3 ноября\n\n## Не решили\n1. Цвет фасада\n## Цифры\n- 12 500\n"
        assertEquals(listOf("Смету шлём до пятницы.", "Монтаж с 3 ноября"), summarySection(summary, "Договорились"))
        assertEquals(listOf("Цвет фасада"), summarySection(summary, "Не решили"))
        assertEquals(emptyList<String>(), summarySection("## Договорились\n- Ничего конкретного.\n", "Договорились"))
        assertEquals(emptyList<String>(), summarySection(summary, "Задачи"))
    }
}
