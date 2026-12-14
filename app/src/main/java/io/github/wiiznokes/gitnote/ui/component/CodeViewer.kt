package io.github.wiiznokes.gitnote.ui.component

import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import io.github.wiiznokes.gitnote.manager.CodeSpan
import io.github.wiiznokes.gitnote.manager.CodeTokenType
import io.github.wiiznokes.gitnote.manager.highlightCode
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Scroll state for the locked code viewer, driven by the native
 * [ScrollView] and read by the fast-scroll thumb.
 */
class CodeViewerState {
    var fraction by mutableFloatStateOf(0f)
        private set
    var thumbFraction by mutableFloatStateOf(0.12f)
        private set
    var isScrollable by mutableStateOf(false)
        private set

    private var scrollView: ScrollView? = null
    private var textView: TextView? = null

    /** Fraction to restore once the viewer first lays out (locking). */
    var pendingFraction: Float? = null

    internal fun attach(scrollView: ScrollView, textView: TextView) {
        this.scrollView = scrollView
        this.textView = textView
        update()
    }

    internal fun update() {
        val sv = scrollView ?: return
        val child = sv.getChildAt(0) ?: return
        val maxScroll = (child.height - sv.height).coerceAtLeast(0)
        isScrollable = maxScroll > 0
        fraction = if (maxScroll > 0) {
            (sv.scrollY.toFloat() / maxScroll).coerceIn(0f, 1f)
        } else {
            0f
        }
        thumbFraction = if (child.height > 0) {
            (sv.height.toFloat() / child.height).coerceIn(0.02f, 1f)
        } else {
            0.12f
        }
        val pending = pendingFraction
        if (pending != null && maxScroll > 0) {
            pendingFraction = null
            sv.scrollTo(0, (maxScroll * pending).roundToInt())
        }
    }

    fun scrollToFraction(fraction: Float) {
        val sv = scrollView ?: return
        val child = sv.getChildAt(0) ?: return
        val maxScroll = (child.height - sv.height).coerceAtLeast(0)
        if (maxScroll > 0) {
            sv.scrollTo(0, (maxScroll * fraction.coerceIn(0f, 1f)).roundToInt())
        }
    }

    /** Scroll so the line containing [offset] is at the top (find/outline). */
    fun scrollToOffset(offset: Int) {
        val sv = scrollView ?: return
        val tv = textView ?: return
        val layout = tv.layout ?: return
        val line = layout.getLineForOffset(
            offset.coerceIn(0, (tv.text?.length ?: 0).coerceAtLeast(0))
        )
        sv.scrollTo(0, layout.getLineTop(line))
    }
}

/**
 * Locked (read-only) viewer for code files.
 *
 * The editor field holds the whole file in one Compose paragraph; with
 * thousands of highlight spans that paragraph is what made scrolling a
 * long `.py` file ghost and stutter on device. A native selectable
 * [TextView] inside a [ScrollView] only draws the visible lines, keeps
 * long-press selection/copy, and scrolls like MT Manager. Highlight spans
 * are computed off the main thread and applied as native spans once.
 */
@Composable
fun CodeViewer(
    text: String,
    extension: String,
    state: CodeViewerState,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val dark = colorScheme.background.luminance() < 0.5f
    val spans by produceState<List<CodeSpan>>(
        initialValue = emptyList(),
        text,
        extension,
    ) {
        value = withContext(Dispatchers.Default) {
            highlightCode(text, extension)
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            val textView = TextView(context).apply {
                typeface = Typeface.MONOSPACE
                textSize = 16f
                includeFontPadding = false
                setTextIsSelectable(true)
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                val density = resources.displayMetrics.density
                setPadding(
                    (16 * density).roundToInt(),
                    (8 * density).roundToInt(),
                    (32 * density).roundToInt(),
                    (8 * density).roundToInt(),
                )
            }
            ScrollView(context).apply {
                isFillViewport = true
                isVerticalScrollBarEnabled = false
                overScrollMode = ScrollView.OVER_SCROLL_NEVER
                addView(textView)
                setOnScrollChangeListener { _, _, _, _, _ -> state.update() }
                addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    state.update()
                }
                state.attach(this, textView)
            }
        },
        update = { scrollView ->
            val textView = scrollView.getChildAt(0) as TextView
            scrollView.setBackgroundColor(colorScheme.background.toArgb())
            textView.setTextColor(colorScheme.onBackground.toArgb())
            textView.highlightColor =
                colorScheme.primary.copy(alpha = 0.3f).toArgb()
            val current = textView.text
            val needsText = current == null || current.toString() != text ||
                (current as? Spanned)?.getSpans(
                    0, current.length, ForegroundColorSpan::class.java
                )?.size != spans.size
            if (needsText) {
                val spannable = SpannableString(text)
                for (span in spans) {
                    spannable.setSpan(
                        ForegroundColorSpan(
                            codeTokenColor(span.type, dark).toArgb()
                        ),
                        span.start,
                        span.end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                    if (span.type == CodeTokenType.COMMENT) {
                        spannable.setSpan(
                            StyleSpan(Typeface.ITALIC),
                            span.start,
                            span.end,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                        )
                    }
                }
                textView.text = spannable
                scrollView.post { state.update() }
            }
        },
    )
}
