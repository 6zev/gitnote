package io.github.wiiznokes.gitnote.ui.component

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.roundToInt

/**
 * Scroll state for the read-only code viewer, driven by the [ScrollView]'s
 * own scroll offset and read by the fast-scroll thumb. Find/outline jumps
 * go through [scrollToOffset]; the fraction carries across edit<->read.
 */
class CodeViewerState {
    var fraction by mutableFloatStateOf(0f)
        private set
    var thumbFraction by mutableFloatStateOf(0.12f)
        private set
    var isScrollable by mutableStateOf(false)
        private set

    /** Fraction to restore once the viewer first lays out (locking). */
    var pendingFraction: Float? = null

    // Find-in-file highlight, set by the find bar. Observable so the
    // viewer reapplies match spans when the query/current match changes.
    var findMatches: List<IntRange> by mutableStateOf(emptyList())
    var currentMatch: IntRange? by mutableStateOf(null)

    private var scrollView: ViewerScrollView? = null
    private var textView: TextView? = null
    private var pendingOffset: Int? = null

    internal fun attach(scrollView: ViewerScrollView, textView: TextView) {
        this.scrollView = scrollView
        this.textView = textView
        update()
    }

    private fun maxScroll(): Int {
        val sv = scrollView ?: return 0
        val tv = textView ?: return 0
        return (tv.height - sv.height).coerceAtLeast(0)
    }

    internal fun update() {
        val sv = scrollView ?: return
        val tv = textView ?: return
        if (sv.height == 0 || tv.height == 0) return
        val max = maxScroll()
        // Scroll events fire per frame: only write state when the value
        // actually moved enough to see, otherwise every frame recomposes
        // the thumb for nothing.
        val newScrollable = max > 0
        if (isScrollable != newScrollable) isScrollable = newScrollable
        val newFraction = if (max > 0) {
            (sv.scrollY.toFloat() / max).coerceIn(0f, 1f)
        } else {
            0f
        }
        if (kotlin.math.abs(newFraction - fraction) > 0.001f ||
            newFraction == 0f || newFraction == 1f
        ) {
            fraction = newFraction
        }
        val newThumbFraction = if (tv.height > 0) {
            (sv.height.toFloat() / tv.height).coerceIn(0.02f, 1f)
        } else {
            0.12f
        }
        if (kotlin.math.abs(newThumbFraction - thumbFraction) > 0.001f) {
            thumbFraction = newThumbFraction
        }
        val pending = pendingFraction
        if (pending != null && max > 0) {
            pendingFraction = null
            sv.scrollTo(0, (max * pending).roundToInt())
        }
        val offset = pendingOffset
        if (offset != null && tv.layout != null) {
            pendingOffset = null
            scrollToOffset(offset)
        }
    }

    fun scrollToFraction(fraction: Float) {
        val sv = scrollView ?: return
        val max = maxScroll()
        if (max <= 0) return
        // A thumb jump must win over a running fling: starting a
        // zero-velocity fling replaces the fling animation, so its
        // momentum cannot override the jump on the next frame.
        sv.fling(0)
        sv.scrollTo(0, (max * fraction.coerceIn(0f, 1f)).roundToInt())
    }

    /** Scroll so the line containing [offset] is at the top (find/outline). */
    fun scrollToOffset(offset: Int) {
        val sv = scrollView ?: run {
            pendingOffset = offset
            return
        }
        val tv = textView ?: run {
            pendingOffset = offset
            return
        }
        val layout = tv.layout ?: run {
            pendingOffset = offset
            return
        }
        val clamped = offset.coerceIn(0, tv.text?.length ?: 0)
        val line = layout.getLineForOffset(clamped)
        sv.fling(0)
        sv.scrollTo(0, layout.getLineTop(line).coerceIn(0, maxScroll()))
    }
}

/** ScrollView that reports scroll changes to the viewer state. */
internal class ViewerScrollView(context: Context) : ScrollView(context) {
    var onScrollChangedCallback: (() -> Unit)? = null

    override fun onScrollChanged(
        horiz: Int,
        vert: Int,
        oldHoriz: Int,
        oldVert: Int,
    ) {
        super.onScrollChanged(horiz, vert, oldHoriz, oldVert)
        onScrollChangedCallback?.invoke()
    }
}

/** Bookkeeping kept on the TextView so updates stay cheap. */
private class ViewerHolder {
    var lastText: String? = null
    var lastBackgroundArgb: Int = 0
    var lastTextArgb: Int = 0
    var lastSelectionArgb: Int = 0
    var appliedMatches: List<IntRange>? = null
    var appliedCurrent: IntRange? = null
    var appliedForText: String? = null
    val findSpans = mutableListOf<Any>()
}

/**
 * Read-only viewer for code files: a native selectable [TextView] holding
 * the whole plain text inside a [ScrollView].
 *
 * Selection is Android's own over the full text, so long-press handles,
 * the Copy/Select-all popup and select-all itself cover the entire file
 * and copy copies all of it. The previous virtualized line list could
 * only select composed (visible) lines, and intercepting the Compose
 * text toolbar to fake whole-file selection did not take effect on
 * device. Text is plain (syntax highlighting was removed entirely);
 * the only spans are find-in-file match backgrounds, few by nature.
 * The view is not editable and has no input type, so tapping or
 * long-pressing cannot raise the keyboard.
 *
 * A whole-file TextView once scrolled poorly here, but that was with
 * thousands of syntax-colour spans; plain text plus find spans is the
 * trade this makes for real whole-file selection, and scroll smoothness
 * on a long file is a device check, not a CI claim.
 */
@Composable
fun CodeViewer(
    text: String,
    state: CodeViewerState,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    // Read here so find changes recompose and reapply spans in update.
    val findMatches = state.findMatches
    val currentMatch = state.currentMatch

    AndroidView(
        modifier = modifier,
        factory = { context ->
            val density = context.resources.displayMetrics.density
            val textView = TextView(context).apply {
                typeface = Typeface.MONOSPACE
                textSize = 16f
                includeFontPadding = false
                setLineSpacing(0f, 23f / 16f)
                gravity = Gravity.TOP or Gravity.START
                setTextIsSelectable(true)
                // Selectable but read-only: no input type, and never
                // show the soft keyboard on focus.
                showSoftInputOnFocus = false
                isVerticalScrollBarEnabled = false
                overScrollMode = TextView.OVER_SCROLL_NEVER
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                setPadding(
                    (16 * density).roundToInt(),
                    (8 * density).roundToInt(),
                    (32 * density).roundToInt(),
                    (8 * density).roundToInt(),
                )
                tag = ViewerHolder()
            }
            ViewerScrollView(context).apply {
                isVerticalScrollBarEnabled = false
                overScrollMode = ScrollView.OVER_SCROLL_NEVER
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                addView(textView)
                onScrollChangedCallback = { state.update() }
                addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    state.update()
                }
                textView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    state.update()
                }
                state.attach(this, textView)
            }
        },
        update = { scrollView ->
            val textView = scrollView.getChildAt(0) as TextView
            val holder = textView.tag as ViewerHolder
            val backgroundArgb = colorScheme.background.toArgb()
            if (holder.lastBackgroundArgb != backgroundArgb) {
                holder.lastBackgroundArgb = backgroundArgb
                scrollView.setBackgroundColor(backgroundArgb)
                textView.setBackgroundColor(backgroundArgb)
            }
            val textArgb = colorScheme.onBackground.toArgb()
            if (holder.lastTextArgb != textArgb) {
                holder.lastTextArgb = textArgb
                textView.setTextColor(textArgb)
            }
            val selectionArgb =
                colorScheme.primary.copy(alpha = 0.35f).toArgb()
            if (holder.lastSelectionArgb != selectionArgb) {
                holder.lastSelectionArgb = selectionArgb
                textView.highlightColor = selectionArgb
            }
            if (text !== holder.lastText && text != holder.lastText) {
                holder.lastText = text
                holder.appliedMatches = null
                holder.appliedCurrent = null
                holder.appliedForText = null
                holder.findSpans.clear()
                textView.setText(
                    SpannableStringBuilder(text),
                    TextView.BufferType.SPANNABLE,
                )
                textView.post { state.update() }
            }
            val matchesChanged = findMatches !== holder.appliedMatches ||
                currentMatch != holder.appliedCurrent ||
                text != holder.appliedForText
            if (matchesChanged) {
                holder.appliedMatches = findMatches
                holder.appliedCurrent = currentMatch
                holder.appliedForText = text
                val spannable = textView.text as? Spannable
                if (spannable != null) {
                    for (span in holder.findSpans) {
                        spannable.removeSpan(span)
                    }
                    holder.findSpans.clear()
                    for (match in findMatches) {
                        val start = match.first.coerceIn(0, text.length)
                        val end = (match.last + 1).coerceIn(start, text.length)
                        if (end <= start) continue
                        val current = match == currentMatch
                        val background = BackgroundColorSpan(
                            if (current) 0xFFFF9800.toInt()
                            else 0x66FFEB3B
                        )
                        spannable.setSpan(
                            background,
                            start,
                            end,
                            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE,
                        )
                        holder.findSpans.add(background)
                        if (current) {
                            val foreground =
                                ForegroundColorSpan(Color.BLACK)
                            spannable.setSpan(
                                foreground,
                                start,
                                end,
                                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE,
                            )
                            holder.findSpans.add(foreground)
                        }
                    }
                }
            }
        },
    )
}

/** Fast-scroll thumb for the read-only code viewer (real scroll offset). */
@Composable
fun CodeViewerFastScroll(
    state: CodeViewerState,
    modifier: Modifier = Modifier,
) {
    if (!state.isScrollable) return
    val fraction = state.fraction
    FastScrollThumb(
        fraction = fraction,
        thumbFraction = state.thumbFraction,
        label = "${(fraction * 100).roundToInt()}%",
        onDragFraction = { f -> state.scrollToFraction(f) },
        modifier = modifier,
    )
}
