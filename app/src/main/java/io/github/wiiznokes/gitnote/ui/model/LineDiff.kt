package io.github.wiiznokes.gitnote.ui.model

enum class DiffLineType { Context, Added, Removed }

data class DiffLine(val type: DiffLineType, val text: String)

/**
 * Line diff between two versions of a note (old -> new), for the history
 * and conflict screens. Common prefix/suffix are trimmed first; the LCS
 * table is capped so a huge note cannot allocate an unbounded matrix -
 * beyond the cap the middle is shown as removed-then-added, which is still
 * a faithful representation of the change.
 */
fun lineDiff(old: String, new: String, maxTableCells: Int = 2_250_000): List<DiffLine> {
    val oldLines = old.lines()
    val newLines = new.lines()

    var prefix = 0
    while (prefix < oldLines.size && prefix < newLines.size &&
        oldLines[prefix] == newLines[prefix]
    ) {
        prefix++
    }

    var suffix = 0
    while (suffix < oldLines.size - prefix && suffix < newLines.size - prefix &&
        oldLines[oldLines.size - 1 - suffix] == newLines[newLines.size - 1 - suffix]
    ) {
        suffix++
    }

    val result = mutableListOf<DiffLine>()
    for (i in 0 until prefix) {
        result.add(DiffLine(DiffLineType.Context, oldLines[i]))
    }

    val oldMid = oldLines.subList(prefix, oldLines.size - suffix)
    val newMid = newLines.subList(prefix, newLines.size - suffix)

    if (oldMid.isEmpty() || newMid.isEmpty() ||
        oldMid.size.toLong() * newMid.size.toLong() > maxTableCells
    ) {
        oldMid.forEach { result.add(DiffLine(DiffLineType.Removed, it)) }
        newMid.forEach { result.add(DiffLine(DiffLineType.Added, it)) }
    } else {
        result.addAll(lcsDiff(oldMid, newMid))
    }

    for (i in oldLines.size - suffix until oldLines.size) {
        result.add(DiffLine(DiffLineType.Context, oldLines[i]))
    }

    return result
}

private fun lcsDiff(old: List<String>, new: List<String>): List<DiffLine> {
    // lengths[i][j] = LCS length of old[i..] and new[j..]
    val lengths = Array(old.size + 1) { IntArray(new.size + 1) }
    for (i in old.size - 1 downTo 0) {
        for (j in new.size - 1 downTo 0) {
            lengths[i][j] = if (old[i] == new[j]) {
                lengths[i + 1][j + 1] + 1
            } else {
                maxOf(lengths[i + 1][j], lengths[i][j + 1])
            }
        }
    }

    val result = mutableListOf<DiffLine>()
    var i = 0
    var j = 0
    while (i < old.size && j < new.size) {
        when {
            old[i] == new[j] -> {
                result.add(DiffLine(DiffLineType.Context, old[i]))
                i++; j++
            }
            lengths[i + 1][j] >= lengths[i][j + 1] -> {
                result.add(DiffLine(DiffLineType.Removed, old[i]))
                i++
            }
            else -> {
                result.add(DiffLine(DiffLineType.Added, new[j]))
                j++
            }
        }
    }
    while (i < old.size) {
        result.add(DiffLine(DiffLineType.Removed, old[i]))
        i++
    }
    while (j < new.size) {
        result.add(DiffLine(DiffLineType.Added, new[j]))
        j++
    }
    return result
}
