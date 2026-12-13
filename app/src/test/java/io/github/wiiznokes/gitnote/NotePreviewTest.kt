package io.github.wiiznokes.gitnote

import io.github.wiiznokes.gitnote.ui.model.notePreviewContent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NotePreviewTest {

    @Test
    fun shortContentIsUntouched() {
        val content = "# title\n\nhello"
        assertEquals(content, notePreviewContent(content, showFullNoteHeight = false))
    }

    @Test
    fun fullHeightKeepsWholeContent() {
        val content = "a".repeat(10_000)
        assertEquals(content, notePreviewContent(content, showFullNoteHeight = true))
    }

    @Test
    fun longContentIsTruncatedAtLineBreak() {
        val line = "x".repeat(99)
        val content = (line + "\n").repeat(100)

        val preview = notePreviewContent(content, showFullNoteHeight = false, maxChars = 2000)

        assertTrue(preview.length <= 2000, "preview was ${preview.length} chars")
        assertTrue(content.startsWith(preview))
        // cut on a line boundary: no partial line at the end
        assertTrue(preview.lines().all { it == line })
    }

    @Test
    fun singleLongLineIsHardTruncated() {
        val content = "a".repeat(10_000)

        val preview = notePreviewContent(content, showFullNoteHeight = false, maxChars = 2000)

        assertEquals(2000, preview.length)
    }

    @Test
    fun earlyLineBreakDoesNotShrinkPreviewTooMuch() {
        // a line break near the start must not cut the preview down to it
        val content = "hi\n" + "a".repeat(10_000)

        val preview = notePreviewContent(content, showFullNoteHeight = false, maxChars = 2000)

        assertEquals(2000, preview.length)
    }
}
