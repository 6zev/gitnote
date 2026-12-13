package io.github.wiiznokes.gitnote.ui.model

/** One commit that touched a note, as reported by the Rust history walk. */
data class NoteHistoryEntry(
    val oid: String,
    val timeMillis: Long,
    val authorName: String,
    val authorEmail: String,
    val message: String,
    /** Path of the note in this commit (differs before a rename). */
    val path: String,
) {
    val shortOid: String get() = oid.take(7)
}

/** A note deleted in history and still absent from HEAD. */
data class DeletedNoteEntry(
    val path: String,
    val deletionOid: String,
    /** Parent of the deletion commit: the content lives there. */
    val parentOid: String,
    val timeMillis: Long,
    val authorName: String,
    val authorEmail: String,
    val message: String,
)

/** Which side of a merge conflict to read. Codes match the Rust side. */
enum class ConflictSide(val code: Int) {
    Ancestor(0),
    Ours(1),
    Theirs(2),
}

sealed interface PullOutcome {
    data object Clean : PullOutcome
    data class Conflict(val paths: List<String>) : PullOutcome
}
