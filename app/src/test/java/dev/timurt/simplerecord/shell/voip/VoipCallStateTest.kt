package dev.timurt.simplerecord.shell.voip

import dev.timurt.simplerecord.shell.voip.VoipCallState.Change
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoipCallStateTest {
    private val whatsapp = "com.whatsapp"
    private val telegram = "org.telegram.messenger"
    private val shell = "com.android.shell"
    private val state = VoipCallState(ownPackages = setOf(shell))
    private val changes = mutableListOf<Change>()

    private fun mode(on: Boolean, atMs: Long) { changes += state.onMode(on, atMs) }
    private fun recording(atMs: Long, vararg packages: String?) { changes += state.onRecordings(packages.toList(), atMs) }
    private fun ticks(fromMs: Long, toMs: Long) { for (t in fromMs..toMs step 500) changes += state.tick(t) }

    @Test
    fun `call starts once the signal held and ends after it is gone`() {
        mode(true, 0)
        recording(100, whatsapp)
        ticks(500, 1_500)
        assertEquals(emptyList<Change>(), changes)
        ticks(2_100, 2_100)
        assertEquals(listOf(Change.Started(whatsapp, 100)), changes)
        mode(false, 60_000)
        recording(60_000)
        ticks(60_500, 64_500)
        assertEquals(1, changes.size)
        ticks(65_000, 65_000)
        assertEquals(Change.Ended(whatsapp, 64_900), changes.last())
        assertFalse(state.needsTicks)
    }

    @Test
    fun `whatsapp dropping the mode for four seconds stays one call`() {
        mode(true, 0)
        recording(0, whatsapp)
        ticks(0, 3_000)
        mode(false, 3_000)
        recording(3_000)
        ticks(3_500, 6_500)
        mode(true, 7_000)
        recording(7_000, whatsapp)
        ticks(7_000, 20_000)
        assertEquals(listOf(Change.Started(whatsapp, 0)), changes)
        assertTrue(state.active)
    }

    @Test
    fun `mode without a recording is not a call`() {
        mode(true, 0)
        ticks(0, 6_000)
        mode(false, 6_000)
        ticks(6_000, 12_000)
        assertEquals(emptyList<Change>(), changes)
    }

    @Test
    fun `own shell capture does not count, an unknown package does`() {
        mode(true, 0)
        recording(0, shell)
        ticks(0, 5_000)
        assertEquals(emptyList<Change>(), changes)
        recording(5_000, shell, null)
        ticks(5_000, 7_000)
        assertEquals(listOf(Change.Started(null, 5_000)), changes)
    }

    @Test
    fun `second messenger right after the first ends one call and starts another`() {
        mode(true, 0)
        recording(0, whatsapp)
        ticks(0, 30_000)
        recording(30_000, telegram)
        ticks(30_500, 40_000)
        assertEquals(
            listOf(Change.Started(whatsapp, 0), Change.Ended(whatsapp, 35_000), Change.Started(telegram, 30_000)),
            changes,
        )
    }
}
