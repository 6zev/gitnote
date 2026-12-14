package io.github.wiiznokes.gitnote

import io.github.wiiznokes.gitnote.manager.editorOffsetAfterConsumed
import io.github.wiiznokes.gitnote.manager.editorScrollFraction
import io.github.wiiznokes.gitnote.manager.editorViewportFraction
import io.github.wiiznokes.gitnote.manager.maxEditorScrollOffset
import io.github.wiiznokes.gitnote.manager.reconciledEditorOffset
import org.junit.Assert.assertEquals
import org.junit.Test

class EditorScrollMathTest {

    @Test
    fun maxOffsetAndFraction() {
        assertEquals(700f, maxEditorScrollOffset(1000f, 300f), 0.001f)
        assertEquals(0f, maxEditorScrollOffset(200f, 300f), 0.001f)
        assertEquals(0.5f, editorScrollFraction(350f, 700f), 0.001f)
        assertEquals(0f, editorScrollFraction(350f, 0f), 0.001f)
        assertEquals(1f, editorScrollFraction(900f, 700f), 0.001f)
    }

    @Test
    fun consumedDeltaSignAndClamp() {
        // scrolling down: the field consumes a negative delta
        assertEquals(150f, editorOffsetAfterConsumed(100f, -50f, 700f), 0.001f)
        // scrolling back up: positive delta
        assertEquals(60f, editorOffsetAfterConsumed(100f, 40f, 700f), 0.001f)
        assertEquals(700f, editorOffsetAfterConsumed(690f, -50f, 700f), 0.001f)
        assertEquals(0f, editorOffsetAfterConsumed(10f, 50f, 700f), 0.001f)
    }

    @Test
    fun reconcileOnlyMovesWhenCaretLineIsOutsideViewport() {
        // caret line already visible: manual scroll position is kept
        assertEquals(
            400f,
            reconciledEditorOffset(400f, 300f, lineTopPx = 500f, lineBottomPx = 524f, 700f),
            0.001f,
        )
        // jump below: line bottom lands on the viewport bottom
        assertEquals(
            624f,
            reconciledEditorOffset(0f, 300f, lineTopPx = 900f, lineBottomPx = 924f, 700f),
            0.001f,
        )
        // jump above: line top lands on the viewport top
        assertEquals(
            100f,
            reconciledEditorOffset(700f, 300f, lineTopPx = 100f, lineBottomPx = 124f, 700f),
            0.001f,
        )
        // clamped at the end of the file
        assertEquals(
            700f,
            reconciledEditorOffset(0f, 300f, lineTopPx = 976f, lineBottomPx = 1000f, 700f),
            0.001f,
        )
    }

    @Test
    fun viewportFraction() {
        assertEquals(0.3f, editorViewportFraction(300f, 1000f), 0.001f)
        assertEquals(1f, editorViewportFraction(300f, 0f), 0.001f)
        assertEquals(1f, editorViewportFraction(1200f, 1000f), 0.001f)
    }
}
