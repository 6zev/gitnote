package io.github.wiiznokes.gitnote.manager

/**
 * Pure scroll arithmetic for the editor fast-scroll thumb.
 *
 * The value-based text field does not expose its internal scroll state, so
 * the UI tracks the offset from nested-scroll deltas and reconciles it with
 * caret line metrics whenever the field itself scrolls the caret into view.
 * Keeping the arithmetic here makes the sign conventions unit-testable.
 */

/** Maximum vertical scroll offset for [contentHeightPx] in [viewportHeightPx]. */
fun maxEditorScrollOffset(contentHeightPx: Float, viewportHeightPx: Float): Float =
    (contentHeightPx - viewportHeightPx).coerceAtLeast(0f)

/** Scroll position as a 0..1 fraction; 0 when there is nothing to scroll. */
fun editorScrollFraction(offsetPx: Float, maxOffsetPx: Float): Float =
    if (maxOffsetPx <= 0f) 0f else (offsetPx / maxOffsetPx).coerceIn(0f, 1f)

/**
 * Offset after the field consumed a nested-scroll delta. Scrolling down
 * (content moving up) reports a negative [consumedYPx] and increases the
 * offset; scrolling back up reports a positive delta and decreases it.
 */
fun editorOffsetAfterConsumed(
    currentOffsetPx: Float,
    consumedYPx: Float,
    maxOffsetPx: Float,
): Float = (currentOffsetPx - consumedYPx).coerceIn(0f, maxOffsetPx.coerceAtLeast(0f))

/**
 * The offset a bring-caret-into-view scroll lands on: unchanged while the
 * caret line is already visible, otherwise the smallest move that reveals
 * it (line top at the viewport top when moving up, line bottom at the
 * viewport bottom when moving down).
 */
fun reconciledEditorOffset(
    currentOffsetPx: Float,
    viewportHeightPx: Float,
    lineTopPx: Float,
    lineBottomPx: Float,
    maxOffsetPx: Float,
): Float {
    if (viewportHeightPx <= 0f) return currentOffsetPx.coerceIn(0f, maxOffsetPx.coerceAtLeast(0f))
    val target = when {
        lineTopPx < currentOffsetPx -> lineTopPx
        lineBottomPx > currentOffsetPx + viewportHeightPx ->
            lineBottomPx - viewportHeightPx
        else -> currentOffsetPx
    }
    return target.coerceIn(0f, maxOffsetPx.coerceAtLeast(0f))
}

/** Fraction of the content visible at once, for sizing the thumb. */
fun editorViewportFraction(viewportHeightPx: Float, contentHeightPx: Float): Float =
    if (contentHeightPx <= 0f) 1f
    else (viewportHeightPx / contentHeightPx).coerceIn(0f, 1f)
