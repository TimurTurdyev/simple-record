package dev.timurt.simplerecord.recording.output

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SessionJournalPartsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `parts continue after a restart instead of starting over`() {
        val dir = tmp.newFolder()
        assertEquals(1, SessionJournal(dir).claimPart("100_7001", requested = 1))
        // A new process asks for part 1 again for the same call.
        assertEquals(2, SessionJournal(dir).claimPart("100_7001", requested = 1))
        assertEquals(3, SessionJournal(dir).claimPart("100_7001", requested = 2))
    }

    @Test
    fun `different calls are numbered independently`() {
        val journal = SessionJournal(tmp.newFolder())
        assertEquals(1, journal.claimPart("100_7001", 1))
        assertEquals(1, journal.claimPart("200_7002", 1))
    }

    @Test
    fun `stale part records are forgotten`() {
        val journal = SessionJournal(tmp.newFolder())
        val now = 10L * 24 * 60 * 60 * 1000
        journal.claimPart("100_7001", 1, nowMs = now)
        val later = System.currentTimeMillis() + 2L * 24 * 60 * 60 * 1000
        assertEquals(1, journal.claimPart("100_7001", 1, nowMs = later))
    }
}
