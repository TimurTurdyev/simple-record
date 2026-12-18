package dev.timurt.simplerecord.macsync

import dev.timurt.simplerecord.core.model.Mark

/** What the Mac changed in the phone's own marks, by the same rules the Mac applies the other way. */
object MarkSync {
    sealed interface Change {
        data class Caption(val id: String, val text: String, val atMs: Long) : Change
        data class Delete(val id: String) : Change
    }

    /** A deletion on the Mac always wins; a caption only when the Mac's edit is newer than the phone's. */
    fun changes(own: List<Mark>, card: MacCard): List<Change> {
        val mine = own.filter { !it.deleted }.associateBy { it.id }
        val deletes = card.deleted.filter { it in mine }.map { Change.Delete(it) }
        val captions = card.notes.mapNotNull { n ->
            val m = mine[n.id] ?: return@mapNotNull null
            if (n.id in card.deleted || n.updatedMs <= m.updatedMs || n.text == m.note.orEmpty()) null
            else Change.Caption(n.id, n.text, n.updatedMs)
        }
        return deletes + captions
    }
}
