package dev.timurt.simplerecord.macsync

import dev.timurt.simplerecord.core.model.Mark
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkSyncTest {
    private fun card(vararg notes: MacCard.Note, deleted: Set<String> = emptySet()) = MacCard("", notes.toList(), emptyList(), deleted)

    private val flag = Mark(atMs = 21_000, note = null, id = "a", createdMs = 100, updatedMs = 100)

    @Test
    fun captionMadeOnTheMacLaterComesToThePhone() {
        val changes = MarkSync.changes(listOf(flag), card(MacCard.Note("a", 21_000, "грунтовка", "note", null, updatedMs = 200)))
        assertEquals(listOf(MarkSync.Change.Caption("a", "грунтовка", 200)), changes)
    }

    @Test
    fun olderMacTextDoesNotOverwriteAPhoneEdit() {
        val edited = flag.copy(note = "купить грунтовку", updatedMs = 300)
        assertEquals(emptyList<MarkSync.Change>(), MarkSync.changes(listOf(edited), card(MacCard.Note("a", 21_000, "грунтовка", "note", null, updatedMs = 200))))
    }

    @Test
    fun deletionOnTheMacWinsOverAnyEdit() {
        val edited = flag.copy(note = "новый текст", updatedMs = 999)
        assertEquals(listOf(MarkSync.Change.Delete("a")), MarkSync.changes(listOf(edited), card(deleted = setOf("a"))))
    }

    @Test
    fun alreadyDeletedHereIsLeftAlone() {
        val gone = flag.copy(deleted = true)
        assertEquals(emptyList<MarkSync.Change>(), MarkSync.changes(listOf(gone), card(MacCard.Note("a", 21_000, "x", "note", null, 500), deleted = setOf("a"))))
    }
}
