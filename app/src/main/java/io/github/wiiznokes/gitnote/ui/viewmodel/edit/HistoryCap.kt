package io.github.wiiznokes.gitnote.ui.viewmodel.edit

/** Undo snapshots kept at most, however small the note is. */
const val HISTORY_MAX_ENTRIES = 100

/**
 * Total characters retained by undo snapshots at most. Every snapshot holds
 * the full text, so without a cap a large note edited for a while keeps
 * hundreds of megabytes of old versions alive.
 */
const val HISTORY_MAX_CHARS = 8_000_000

/**
 * How many snapshots to drop from the undo history. The first entry (the
 * state the note was opened with) and the last one (the current text) are
 * always kept; dropping starts right after the first entry.
 *
 * @param sizes text length of each history entry, oldest first
 */
fun historyEntriesToDrop(
    sizes: List<Int>,
    maxEntries: Int = HISTORY_MAX_ENTRIES,
    maxChars: Int = HISTORY_MAX_CHARS,
): Int {
    var drop = 0
    var totalChars = sizes.sumOf { it.toLong() }

    while (sizes.size - drop > 2 &&
        (sizes.size - drop > maxEntries || totalChars > maxChars)
    ) {
        // index 0 is kept, so the next candidate is drop + 1
        totalChars -= sizes[drop + 1]
        drop++
    }

    return drop
}
