package io.github.wiiznokes.gitnote.ui.component

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import io.github.wiiznokes.gitnote.manager.editorOffsetAfterConsumed
import io.github.wiiznokes.gitnote.manager.editorScrollFraction
import io.github.wiiznokes.gitnote.manager.editorViewportFraction
import io.github.wiiznokes.gitnote.manager.maxEditorScrollOffset
import io.github.wiiznokes.gitnote.manager.reconciledEditorOffset

/**
 * Tracks the editor field's scroll position for the fast-scroll thumb.
 *
 * The value-based `BasicTextField`/`TextField` overloads do not expose
 * their internal scroll state (only the `TextFieldState` overload does, and
 * migrating the editor's state ownership for a scrollbar would put the
 * IME/smart-editor/selection behaviour at risk). So the position is
 * reconstructed from the two signals the field does emit:
 *
 * - nested-scroll deltas it consumes while the user drags/flings, and
 * - text layout metrics, used to reconcile the offset whenever the field
 *   scrolls the caret/selection into view itself (typing, find/outline
 *   jumps, undo, thumb drags).
 *
 * The previous thumb instead showed the caret fraction, so it stayed at the
 * top while the user scrolled through a locked file.
 */
class EditorScrollTracker {

    var offsetPx by mutableFloatStateOf(0f)
        private set

    var maxOffsetPx by mutableFloatStateOf(0f)
        private set

    /**
     * True while the user is actively scrolling/flinging, cleared ~250ms
     * after the last delta. The editor drops syntax colours while this is
     * true: thousands of spans in one paragraph are what made scrolling a
     * long highlighted file ghost on device.
     */
    var isScrolling by mutableStateOf(false)
        private set

    private val idleHandler = Handler(Looper.getMainLooper())
    private val scrollIdle = Runnable { isScrolling = false }

    private var viewportHeightPx by mutableFloatStateOf(0f)
    private var contentHeightPx by mutableFloatStateOf(0f)
    private var topPaddingPx = 0f
    private var verticalPaddingPx = 0f
    private var layoutResult by mutableStateOf<TextLayoutResult?>(null)

    /** Current scroll position, 0 = top of file, 1 = bottom. */
    val fraction: Float
        get() = editorScrollFraction(offsetPx, maxOffsetPx)

    /** Visible share of the file, for sizing the thumb. */
    val thumbFraction: Float
        get() = editorViewportFraction(viewportHeightPx, contentHeightPx)

    /** True once layout metrics say the file actually scrolls. */
    val isScrollable: Boolean
        get() = maxOffsetPx > 0f

    /**
     * Apply to the text field with `Modifier.nestedScroll(...)`. Only
     * observes; never consumes, so scrolling behaviour is untouched.
     */
    val connection: NestedScrollConnection = object : NestedScrollConnection {
        override fun onPostScroll(
            consumed: Offset,
            available: Offset,
            source: NestedScrollSource,
        ): Offset {
            if (consumed.y != 0f) {
                offsetPx = editorOffsetAfterConsumed(offsetPx, consumed.y, maxOffsetPx)
                if (!isScrolling) isScrolling = true
                idleHandler.removeCallbacks(scrollIdle)
                idleHandler.postDelayed(scrollIdle, 250)
            }
            return Offset.Zero
        }
    }

    fun onViewportSize(heightPx: Int, topPaddingPx: Float, verticalPaddingPx: Float) {
        viewportHeightPx = heightPx.toFloat()
        this.topPaddingPx = topPaddingPx
        this.verticalPaddingPx = verticalPaddingPx
        updateMaxOffset()
    }

    fun onTextLayout(result: TextLayoutResult, selection: TextRange) {
        layoutResult = result
        contentHeightPx = result.size.height + verticalPaddingPx
        updateMaxOffset()
        reconcileSelection(selection)
    }

    /**
     * Align the tracked offset with where a bring-selection-into-view
     * scroll lands. A no-op while the selection is already visible, which
     * is what keeps manual scrolling away from the caret intact.
     */
    fun reconcileSelection(selection: TextRange) {
        val layout = layoutResult ?: return
        if (layout.layoutInput.text.isEmpty()) {
            offsetPx = 0f
            return
        }
        val start = selection.min.coerceIn(0, layout.layoutInput.text.length)
        val end = selection.max.coerceIn(start, layout.layoutInput.text.length)
        val lineTop = topPaddingPx + layout.getLineTop(layout.getLineForOffset(start))
        val lineBottom = topPaddingPx + layout.getLineBottom(layout.getLineForOffset(end))
        offsetPx = reconciledEditorOffset(
            currentOffsetPx = offsetPx,
            viewportHeightPx = viewportHeightPx,
            lineTopPx = lineTop,
            lineBottomPx = lineBottom,
            maxOffsetPx = maxOffsetPx,
        )
    }

    /** Expected offset after the field scrolls [caretOffset] into view. */
    fun onCaretJump(caretOffset: Int) {
        reconcileSelection(TextRange(caretOffset))
    }

    /**
     * Caret offset that makes a bring-into-view scroll land at scroll
     * [fraction], from real line metrics rather than a character-count
     * proportion (wrapped code lines make the two diverge). The field
     * scrolls the minimum needed to reveal the caret, so dragging down
     * aims at the line at the bottom of the target viewport and dragging
     * up at the line at its top; aiming at the top line in both directions
     * would leave the viewport a screen behind the finger. Null before
     * the first layout.
     */
    fun caretOffsetForFraction(fraction: Float): Int? {
        val layout = layoutResult ?: return null
        if (layout.lineCount == 0) return null
        val targetOffsetPx = fraction.coerceIn(0f, 1f) * maxOffsetPx
        val aimPx = if (targetOffsetPx >= offsetPx) {
            targetOffsetPx + viewportHeightPx - topPaddingPx - 1f
        } else {
            targetOffsetPx - topPaddingPx
        }.coerceAtLeast(0f)
        val line = layout.getLineForVerticalPosition(aimPx)
            .coerceIn(0, layout.lineCount - 1)
        return layout.getLineStart(line)
    }

    private fun updateMaxOffset() {
        maxOffsetPx = maxEditorScrollOffset(contentHeightPx, viewportHeightPx)
        offsetPx = offsetPx.coerceIn(0f, maxOffsetPx)
    }
}
