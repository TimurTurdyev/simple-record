package dev.timurt.simplerecord.library

import dev.timurt.simplerecord.library.data.CallParts
import org.junit.Assert.assertEquals
import org.junit.Test

class CallPartsTest {
    private data class F(val name: String, val start: Long, val number: String?, val part: Int)

    private fun group(vararg f: F) = CallParts.group(f.toList(), { it.start }, { it.number }, { it.part }).map { g -> g.map { it.name } }

    @Test
    fun `parts of a call join in order, calls newest first`() {
        val grouped = group(
            F("a_part2", 100, "+7001", 2),
            F("b", 200, "+7002", 1),
            F("a_incomplete", 100, "+7001", 1),
        )
        assertEquals(listOf(listOf("b"), listOf("a_incomplete", "a_part2")), grouped)
    }

    @Test
    fun `same second but different numbers stay separate`() {
        assertEquals(2, group(F("x", 100, "+7001", 1), F("y", 100, "+7002", 1)).size)
    }

    @Test
    fun `joined position maps to part and offset and back`() {
        val durations = listOf(12_000L, 31_000L)
        assertEquals(CallParts.Position(0, 5_000), CallParts.locate(durations, 5_000))
        assertEquals(CallParts.Position(1, 0), CallParts.locate(durations, 12_000))
        assertEquals(CallParts.Position(1, 8_000), CallParts.locate(durations, 20_000))
        assertEquals(20_000L, CallParts.joined(durations, 1, 8_000))
    }

    @Test
    fun `position past the end stays in the last part`() {
        assertEquals(CallParts.Position(1, 40_000), CallParts.locate(listOf(10_000L, 30_000L), 50_000))
    }
}
