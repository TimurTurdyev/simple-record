package dev.timurt.simplerecord.recording.output

import dev.timurt.simplerecord.recording.output.RecoveryScanner.Decision
import org.junit.Assert.assertEquals
import org.junit.Test

class RecoveryScannerTest {
    private fun entry(name: String) = JournalEntry("id", "content://x/$name", name, 0L)

    @Test
    fun `missing file only drops the journal entry`() {
        assertEquals(Decision.DropEntry, RecoveryScanner.decide(entry("a.ogg"), null))
    }

    @Test
    fun `header-only file is deleted`() {
        assertEquals(Decision.DeleteFile, RecoveryScanner.decide(entry("a.ogg"), 0))
        assertEquals(Decision.DeleteFile, RecoveryScanner.decide(entry("a.ogg"), RecoveryScanner.MIN_AUDIO_BYTES - 1))
    }

    @Test
    fun `file with audio is marked incomplete once`() {
        assertEquals(
            Decision.MarkIncomplete("2026-10-19_12-00-00_in_+7000_incomplete.ogg"),
            RecoveryScanner.decide(entry("2026-10-19_12-00-00_in_+7000.ogg"), 500_000),
        )
        assertEquals(Decision.DropEntry, RecoveryScanner.decide(entry("b_incomplete.ogg"), 500_000))
    }
}
