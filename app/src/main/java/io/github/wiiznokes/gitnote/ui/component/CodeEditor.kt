package io.github.wiiznokes.gitnote.ui.component

import android.content.Context
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.widget.OverScroller
import android.view.ViewGroup
import android.widget.EditText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.roundToInt

/**
 * Scroll state for the native code editor, driven by the [EditText]'s own
 * scroll offset and read by the fast-scroll thumb.
 */
class CodeEditorState {
    var fraction by mutableFloatStateOf(0f)
        private set
    var thumbFraction by mutableFloatStateOf(0.12f)
        private set
    var isScrollable by mutableStateOf(false)
        private set

    private var editText: EditText? = null

    /** Fraction to restore once the editor first lays out (unlocking). */
    var pendingFraction: Float? = null

    // Find-in-file highlight, set by the find bar.
    var findMatches: List<IntRange> by mutableStateOf(emptyList())
    var currentMatch: IntRange? by mutableStateOf(null)

    internal fun attach(editText: EditText) {
        this.editText = editText
        update()
    }

    private fun maxScroll(): Int {
        val et = editText ?: return 0
        val layout = et.layout ?: return 0
        val contentHeight = layout.height + et.paddingTop + et.paddingBottom
        return (contentHeight - et.height).coerceAtLeast(0)
    }

    internal fun update() {
        val et = editText ?: return
        val layout = et.layout ?: return
        val max = maxScroll()
        // Scroll events fire per frame: only write state when the value
        // actually moved enough to see, otherwise every frame recomposes
        // the thumb (and restarts its animations) for nothing.
        val newScrollable = max > 0
        if (isScrollable != newScrollable) isScrollable = newScrollable
        val newFraction = if (max > 0) {
            (et.scrollY.toFloat() / max).coerceIn(0f, 1f)
        } else {
            0f
        }
        if (kotlin.math.abs(newFraction - fraction) > 0.001f ||
            newFraction == 0f || newFraction == 1f
        ) {
            fraction = newFraction
        }
        val contentHeight = layout.height + et.paddingTop + et.paddingBottom
        val newThumbFraction = if (contentHeight > 0) {
            (et.height.toFloat() / contentHeight).coerceIn(0.02f, 1f)
        } else {
            0.12f
        }
        if (kotlin.math.abs(newThumbFraction - thumbFraction) > 0.001f) {
            thumbFraction = newThumbFraction
        }
        val pending = pendingFraction
        if (pending != null && max > 0) {
            pendingFraction = null
            et.scrollTo(0, (max * pending).roundToInt())
        }
    }

    fun scrollToFraction(fraction: Float) {
        val et = editText ?: return
        val max = maxScroll()
        if (max <= 0) return
        val targetY = (max * fraction.coerceIn(0f, 1f)).roundToInt()
        // Move the caret to the target line first: EditText keeps the
        // caret in view, so scrolling alone snapped straight back to
        // the caret and thumb drags appeared to do nothing.
        val layout = et.layout
        if (layout != null) {
            val line = layout.getLineForVertical(targetY)
            val offset = layout.getLineStart(line)
                .coerceIn(0, et.text?.length ?: 0)
            if (et.selectionStart != offset || et.selectionEnd != offset) {
                // Suppress the selection callback: reporting every drag
                // frame recomposed the whole screen and ghosted the text.
                val codeEt = et as? CodeEditText
                codeEt?.applyingExternal = true
                et.setSelection(offset)
                codeEt?.applyingExternal = false
            }
        }
        (et as? CodeEditText)?.stopFling()
        et.scrollTo(0, targetY)
        // Large jumps leave stale pixels in the hardware layer; force a
        // clean full redraw instead of a partial dirty-region update.
        et.invalidate()
    }

    /**
     * Move caret to [offset] and scroll its line to the top. Find jumps
     * pass [requestFocus] = false so focus stays in the find query
     * field and typing cannot replace the selected match.
     */
    fun scrollToOffset(offset: Int, length: Int = 0, requestFocus: Boolean = true) {
        val et = editText ?: return
        val textLength = et.text?.length ?: 0
        val start = offset.coerceIn(0, textLength)
        val end = (offset + length).coerceIn(start, textLength)
        if (requestFocus) et.requestFocus()
        et.setSelection(start, end)
        val layout = et.layout ?: return
        val line = layout.getLineForOffset(start)
        et.scrollTo(0, layout.getLineTop(line))
    }

    fun requestFocus() {
        editText?.requestFocus()
    }
}

/** EditText that reports scroll/selection to the state and VM callbacks. */
private class CodeEditText(context: Context) : EditText(context) {

    init {
        // Hardware-layer partial redraws left stale pixels behind during
        // fast thumb scrubbing (overlapping ghost text). Software drawing
        // only paints the visible lines and redraws cleanly.
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }
    var onScrollChangedCallback: (() -> Unit)? = null
    var onSelectionChangedCallback: ((Int, Int) -> Unit)? = null

    /** True while Compose pushes a change in; suppresses echo callbacks. */
    var applyingExternal = false

    /** Last text object seen from Compose, to skip whole-file compares. */
    var lastKnownText: String? = null

    /** Last theme colours pushed in, to skip redundant setters. */
    var lastBackgroundArgb: Int = 0
    var lastTextArgb: Int = 0
    var lastSelectionArgb: Int = 0
    var appliedFindMatches: List<IntRange>? = null
    var appliedFindCurrent: IntRange? = null

    // Touch scrolling like MT Manager/QuickEdit: a vertical drag scrolls
    // the content with fling. Plain EditText eats the drag to move the
    // caret/selection, so a hard swipe barely moved the file. A tap
    // still places the caret and a long press (held before moving)
    // still starts selection, because scroll mode only engages on a
    // quick vertical drag past the touch slop.
    private val scroller = OverScroller(context)
    private var velocityTracker: VelocityTracker? = null
    private var downY = 0f
    private var downTime = 0L
    private var lastY = 0f
    private var touchScrolling = false

    private fun maxScrollY(): Int {
        val layout = layout ?: return 0
        val contentHeight = layout.height + paddingTop + paddingBottom
        return (contentHeight - height).coerceAtLeast(0)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        // The fast-scroll thumb owns the right-edge strip: never start a
        // caret/scroll gesture there, or the editor steals thumb drags.
        if (event.actionMasked == MotionEvent.ACTION_DOWN &&
            event.x > width - 32 * resources.displayMetrics.density
        ) {
            return false
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                downY = event.y
                lastY = event.y
                downTime = event.eventTime
                touchScrolling = false
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain()
                velocityTracker?.addMovement(event)
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(event)
                if (!touchScrolling) {
                    val slop = ViewConfiguration.get(context)
                        .scaledTouchSlop
                    val heldLong = event.eventTime - downTime > 350
                    if (!heldLong &&
                        kotlin.math.abs(event.y - downY) > slop
                    ) {
                        touchScrolling = true
                        // cancel the caret/selection gesture EditText
                        // started, so it does not fight the scroll
                        val cancel = MotionEvent.obtain(event)
                        cancel.action = MotionEvent.ACTION_CANCEL
                        super.onTouchEvent(cancel)
                        cancel.recycle()
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
                if (touchScrolling) {
                    val dy = (lastY - event.y).roundToInt()
                    lastY = event.y
                    if (dy != 0) {
                        scrollTo(
                            0,
                            (scrollY + dy).coerceIn(0, maxScrollY()),
                        )
                    }
                    return true
                }
                lastY = event.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (touchScrolling) {
                    velocityTracker?.addMovement(event)
                    velocityTracker?.computeCurrentVelocity(1000)
                    val velocityY = velocityTracker?.yVelocity ?: 0f
                    val minFling = ViewConfiguration.get(context)
                        .scaledMinimumFlingVelocity
                    if (event.actionMasked == MotionEvent.ACTION_UP &&
                        kotlin.math.abs(velocityY) > minFling
                    ) {
                        scroller.fling(
                            0,
                            scrollY,
                            0,
                            -velocityY.roundToInt(),
                            0,
                            0,
                            0,
                            maxScrollY(),
                        )
                        postInvalidateOnAnimation()
                    }
                    touchScrolling = false
                    velocityTracker?.recycle()
                    velocityTracker = null
                    return true
                }
                velocityTracker?.recycle()
                velocityTracker = null
            }
        }
        return super.onTouchEvent(event)
    }

    /** Kill any running fling so a thumb jump is not overridden. */
    fun stopFling() {
        if (!scroller.isFinished) scroller.abortAnimation()
        touchScrolling = false
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollTo(0, scroller.currY.coerceIn(0, maxScrollY()))
            postInvalidateOnAnimation()
        }
    }

    override fun onScrollChanged(
        horiz: Int,
        vert: Int,
        oldHoriz: Int,
        oldVert: Int,
    ) {
        super.onScrollChanged(horiz, vert, oldHoriz, oldVert)
        onScrollChangedCallback?.invoke()
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        onSelectionChangedCallback?.invoke(selStart, selEnd)
    }
}

/**
 * Editor for code files on a native [EditText].
 *
 * The Compose field holds the whole file in one paragraph: every keystroke
 * and scroll frame relayouts/redraws that paragraph, which stayed very
 * laggy on a long `.py` file. EditText's DynamicLayout relayouts only
 * the edited lines and
 * draws only the visible region — the MT Manager behaviour. Text/selection
 * round-trip through the same callbacks the Compose field used, so undo
 * history, dirty tracking, find/replace and save are unchanged; external
 * changes (undo/redo, replace-all, insert) are pushed back in. Text is
 * plain: syntax highlighting was removed entirely.
 */
@Composable
fun CodeEditor(
    value: TextFieldValue,
    state: CodeEditorState,
    onValueChange: (TextFieldValue) -> Unit,
    onSelectionChange: (TextRange) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    // Read find state in composition, not only inside the AndroidView
    // update lambda: reads there do not subscribe, so clearing the
    // query or toggling match-case left stale highlight spans behind
    // whenever nothing else recomposed the editor.
    val findMatches = state.findMatches
    val findCurrent = state.currentMatch

    AndroidView(
        modifier = modifier,
        factory = { context ->
            CodeEditText(context).apply {
                typeface = Typeface.MONOSPACE
                textSize = 16f
                includeFontPadding = false
                gravity = Gravity.TOP or Gravity.START
                background = null
                inputType = InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                    InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                isVerticalScrollBarEnabled = false
                overScrollMode = EditText.OVER_SCROLL_NEVER
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                val density = resources.displayMetrics.density
                setPadding(
                    (16 * density).roundToInt(),
                    (8 * density).roundToInt(),
                    (32 * density).roundToInt(),
                    (8 * density).roundToInt(),
                )
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(
                        s: CharSequence?,
                        start: Int,
                        count: Int,
                        after: Int,
                    ) = Unit

                    override fun onTextChanged(
                        s: CharSequence?,
                        start: Int,
                        before: Int,
                        count: Int,
                    ) = Unit

                    override fun afterTextChanged(s: Editable?) {
                        if (this@apply.applyingExternal || s == null) return
                        onValueChange(
                            TextFieldValue(
                                text = s.toString(),
                                selection = TextRange(
                                    selectionStart.coerceAtLeast(0),
                                    selectionEnd.coerceAtLeast(0),
                                ),
                            )
                        )
                    }
                })
                onSelectionChangedCallback = { start, end ->
                    if (!this@apply.applyingExternal && start >= 0 && end >= 0) {
                        onSelectionChange(TextRange(start, end))
                    }
                }
                onScrollChangedCallback = { state.update() }
                addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    state.update()
                }
                state.attach(this)
            }
        },
        update = { editText ->
            fun setApplying(v: Boolean) {
                editText.applyingExternal = v
            }
            val backgroundArgb = colorScheme.background.toArgb()
            if (editText.lastBackgroundArgb != backgroundArgb) {
                editText.lastBackgroundArgb = backgroundArgb
                editText.setBackgroundColor(backgroundArgb)
            }
            val textArgb = colorScheme.onBackground.toArgb()
            if (editText.lastTextArgb != textArgb) {
                editText.lastTextArgb = textArgb
                editText.setTextColor(textArgb)
            }
            val selectionArgb =
                colorScheme.primary.copy(alpha = 0.3f).toArgb()
            if (editText.lastSelectionArgb != selectionArgb) {
                editText.lastSelectionArgb = selectionArgb
                editText.highlightColor = selectionArgb
            }
            val editableNow = editText.text
            // Identity first: the string the watcher reported is the same
            // object Compose hands back, so most updates skip comparing
            // the whole file.
            val textDiffers = editableNow == null ||
                (value.text !== editText.lastKnownText &&
                    (editableNow.length != value.text.length ||
                        editableNow.toString() != value.text))
            if (!textDiffers) editText.lastKnownText = value.text
            if (textDiffers) {
                // External change (undo/redo, replace-all, insert, load).
                setApplying(true)
                editText.setText(value.text)
                val start = value.selection.start
                    .coerceIn(0, value.text.length)
                val end = value.selection.end
                    .coerceIn(start, value.text.length)
                editText.setSelection(start, end)
                setApplying(false)
                editText.lastKnownText = value.text
                editText.post { state.update() }
            } else if (
                editText.selectionStart != value.selection.start ||
                editText.selectionEnd != value.selection.end
            ) {
                setApplying(true)
                val start = value.selection.start
                    .coerceIn(0, value.text.length)
                val end = value.selection.end
                    .coerceIn(start, value.text.length)
                editText.setSelection(start, end)
                setApplying(false)
            }
            // Find highlight spans (few, unlike the retired syntax spans).
            if (findMatches != editText.appliedFindMatches ||
                findCurrent != editText.appliedFindCurrent || textDiffers
            ) {
                editText.appliedFindMatches = findMatches
                editText.appliedFindCurrent = findCurrent
                val editable = editText.text
                if (editable != null) {
                    editable.getSpans(0, editable.length, BackgroundColorSpan::class.java)
                        .forEach { editable.removeSpan(it) }
                    editable.getSpans(0, editable.length, ForegroundColorSpan::class.java)
                        .forEach { editable.removeSpan(it) }
                    for (match in findMatches) {
                        val start = match.first.coerceIn(0, editable.length)
                        val end = (match.last + 1).coerceIn(start, editable.length)
                        if (end <= start) continue
                        val isCurrent = match == findCurrent
                        editable.setSpan(
                            BackgroundColorSpan(
                                if (isCurrent) 0xFFFF9800.toInt() else 0x66FFEB3B
                            ),
                            start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                        )
                        if (isCurrent) {
                            editable.setSpan(
                                ForegroundColorSpan(0xFF000000.toInt()),
                                start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                            )
                        }
                    }
                }
            }
        },
    )
}

/** Fast-scroll thumb for the native code editor (real scroll offset). */
@Composable
fun CodeEditorFastScroll(
    state: CodeEditorState,
    modifier: Modifier = Modifier,
    onDragStart: () -> Unit = {},
) {
    if (!state.isScrollable) return
    val fraction = state.fraction
    FastScrollThumb(
        fraction = fraction,
        thumbFraction = state.thumbFraction,
        label = "${(fraction * 100).roundToInt()}%",
        onDragFraction = { f -> state.scrollToFraction(f) },
        modifier = modifier,
        onDragStart = onDragStart,
    )
}
