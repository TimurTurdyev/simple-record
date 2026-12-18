package dev.timurt.simplerecord.macsync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AskSourceTest {
    @Test
    fun `an answer keeps its sources, a meeting has no file`() {
        val json = """{"answer": "Олег обещал прислать фото в пятницу [1].", "sources": [
            {"record": "r1", "file": "2026-03-12_11-05-40_out_+79000009900.ogg", "kind": "call", "title": "Олег", "date_ms": 1773302740000, "at_ms": 61000, "quote": "в пятницу скину", "cited": true},
            {"record": "r2", "file": null, "kind": "meeting", "title": "Созвон", "date_ms": null, "at_ms": null, "quote": "", "cited": false}]}"""
        val a = AskSource.parseAnswer(json)!!
        assertEquals("Олег обещал прислать фото в пятницу [1].", a.text)
        assertEquals(61_000L, a.sources[0].atMs)
        assertEquals(true, a.sources[0].cited)
        assertNull(a.sources[1].file)
        assertEquals(true, a.sources[1].meeting)
        assertNull(a.sources[1].dateMs)
    }

    @Test
    fun `a broken answer is no answer`() {
        assertNull(AskSource.parseAnswer("""{"sources": []}"""))
    }
}
