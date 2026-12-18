package dev.timurt.simplerecord.recording.output

import org.junit.Assert.assertEquals
import org.junit.Test

class PtsMapperTest {

    @Test
    fun `starts at zero and keeps real spacing`() {
        val mapper = PtsMapper()
        assertEquals(0L, mapper.map(1_000_000L))
        assertEquals(20_000L, mapper.map(1_020_000L))
        assertEquals(1_040_000L, mapper.map(2_040_000L))
    }

    @Test
    fun `equal or slightly older timestamps stay strictly increasing`() {
        val mapper = PtsMapper()
        mapper.map(0L)
        assertEquals(20_000L, mapper.map(20_000L))
        assertEquals(20_001L, mapper.map(20_000L))
        assertEquals(20_002L, mapper.map(15_000L))
        assertEquals(40_000L, mapper.map(40_000L))
    }

    @Test
    fun `large backward jump continues one frame later and keeps following the stream`() {
        val jumps = mutableListOf<Long>()
        val mapper = PtsMapper(onJump = { jumps += it })
        mapper.map(100_000_000L)
        mapper.map(100_020_000L)
        assertEquals(40_000L, mapper.map(1_000L))
        assertEquals(60_000L, mapper.map(21_000L))
        assertEquals(1, jumps.size)
    }

    @Test
    fun `large forward gap is collapsed, small gap is kept`() {
        val mapper = PtsMapper()
        mapper.map(0L)
        assertEquals(3_000_000L, mapper.map(3_000_000L))
        assertEquals(3_020_000L, mapper.map(60_000_000L))
        assertEquals(3_040_000L, mapper.map(60_020_000L))
    }
}
