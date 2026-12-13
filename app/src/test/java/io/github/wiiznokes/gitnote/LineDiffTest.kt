package io.github.wiiznokes.gitnote

import io.github.wiiznokes.gitnote.ui.model.DiffLine
import io.github.wiiznokes.gitnote.ui.model.DiffLineType
import io.github.wiiznokes.gitnote.ui.model.lineDiff
import kotlin.test.Test
import kotlin.test.assertEquals

class LineDiffTest {

    @Test
    fun identicalTextIsAllContext() {
        assertEquals(
            listOf(
                DiffLine(DiffLineType.Context, "a"),
                DiffLine(DiffLineType.Context, "b"),
            ),
            lineDiff("a\nb", "a\nb")
        )
    }

    @Test
    fun changedLineIsRemovedThenAdded() {
        assertEquals(
            listOf(
                DiffLine(DiffLineType.Context, "a"),
                DiffLine(DiffLineType.Removed, "b"),
                DiffLine(DiffLineType.Added, "c"),
                DiffLine(DiffLineType.Context, "d"),
            ),
            lineDiff("a\nb\nd", "a\nc\nd")
        )
    }

    @Test
    fun insertionAndDeletion() {
        assertEquals(
            listOf(
                DiffLine(DiffLineType.Context, "a"),
                DiffLine(DiffLineType.Added, "b"),
            ),
            lineDiff("a", "a\nb")
        )
        assertEquals(
            listOf(
                DiffLine(DiffLineType.Context, "a"),
                DiffLine(DiffLineType.Removed, "b"),
            ),
            lineDiff("a\nb", "a")
        )
    }

    @Test
    fun movedBlockKeepsCommonLines() {
        val diff = lineDiff("a\nb\nc", "b\nc\na")
        // reconstructing both sides from the diff must give the inputs back
        assertEquals(
            listOf("a", "b", "c"),
            diff.filter { it.type != DiffLineType.Added }.map { it.text }
        )
        assertEquals(
            listOf("b", "c", "a"),
            diff.filter { it.type != DiffLineType.Removed }.map { it.text }
        )
    }

    @Test
    fun hugeMiddleFallsBackWithoutLosingLines() {
        val old = (1..100).joinToString("\n") { "old $it" }
        val new = (1..100).joinToString("\n") { "new $it" }
        val diff = lineDiff(old, new, maxTableCells = 10)
        assertEquals(100, diff.count { it.type == DiffLineType.Removed })
        assertEquals(100, diff.count { it.type == DiffLineType.Added })
    }
}
