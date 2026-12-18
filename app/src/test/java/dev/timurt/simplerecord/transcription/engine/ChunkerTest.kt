package dev.timurt.simplerecord.transcription.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChunkerTest {
    private fun s(a: Int, b: Int) = a.toLong() until b.toLong()

    @Test
    fun joinsUntilSoftLimitThenStartsAgain() {
        val c = Chunker(softMax = 15, hardMax = 22)
        assertNull(c.add(s(0, 5)))
        assertNull(c.add(s(7, 12)))
        assertNull("12 long, under 15: keeps growing", c.add(s(13, 16)))
        assertEquals("16 long, past 15: closed", s(0, 16), c.add(s(18, 20)))
        assertEquals(s(18, 20), c.flush())
        assertNull(c.flush())
    }

    @Test
    fun neverGrowsPastHardLimit() {
        val c = Chunker(softMax = 15, hardMax = 22)
        assertNull(c.add(s(0, 10)))
        assertEquals("would reach 25", s(0, 10), c.add(s(14, 25)))
    }

    @Test
    fun longSilenceClosesTheChunk() {
        val c = Chunker(softMax = 15, hardMax = 22)
        assertNull(c.add(s(0, 4)))
        assertNull(c.closeIfIdle(now = 8, idle = 5))
        assertEquals(s(0, 4), c.closeIfIdle(now = 10, idle = 5))
        assertNull(c.flush())
    }
}
