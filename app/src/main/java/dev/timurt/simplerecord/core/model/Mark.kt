package dev.timurt.simplerecord.core.model

import java.util.UUID

/**
 * A moment in a recording the user marked, at [atMs] of its timeline, with an optional [note].
 * [id] and the times let the phone and the Mac edit the same mark: the later [updatedMs] wins, a deleted one stays deleted.
 */
data class Mark(
    val atMs: Long,
    val note: String? = null,
    val id: String = UUID.randomUUID().toString(),
    val createdMs: Long = System.currentTimeMillis(),
    val updatedMs: Long = createdMs,
    val deleted: Boolean = false,
) {
    /** A bare flag or a note with text, as the Mac tells them apart. */
    val kind: String get() = if (note.isNullOrBlank()) "mark" else "note"
}
