package io.github.wiiznokes.gitnote.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wiiznokes.gitnote.manager.CodeTokenType
import io.github.wiiznokes.gitnote.manager.highlightCode
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Scroll state for the locked code viewer: a virtualized line list.
 * The thumb reads [listState] directly; find/outline jumps go through
 * [scrollToOffset].
 */
class CodeViewerState {
    val listState = LazyListState()

    /** Fraction to restore once the viewer first composes (locking). */
    var pendingFraction: Float? = null

    internal var lineOffsets: IntArray = intArrayOf(0)

    // Coloured lines cache: switching edit<->read recomputed the
    // highlight off-main and flashed plain text first. Same text+theme
    // reuses the baked lines instantly.
    internal var cachedText: String? = null
    internal var cachedDark: Boolean? = null
    internal var cachedColoured: List<AnnotatedString>? = null

    // Find-in-file highlight, set by the find bar.
    var findMatches: List<IntRange> = emptyList()
    var currentMatch: IntRange? = null
    internal var scope: CoroutineScope? = null
    private var jumpJob: Job? = null

    private fun jumpToItem(index: Int) {
        val scope = scope ?: return
        jumpJob?.cancel()
        jumpJob = scope.launch {
            listState.scrollToItem(index.coerceAtLeast(0))
        }
    }

    fun scrollToFraction(fraction: Float) {
        val total = listState.layoutInfo.totalItemsCount
        val visible = listState.layoutInfo.visibleItemsInfo.size
        if (total == 0) return
        val maxFirst = (total - visible).coerceAtLeast(0)
        jumpToItem((fraction.coerceIn(0f, 1f) * maxFirst).roundToInt())
    }

    /** Scroll so the line containing [offset] is at the top (find/outline). */
    fun scrollToOffset(offset: Int) {
        val offsets = lineOffsets
        if (offsets.isEmpty()) return
        var line = offsets.binarySearch(offset)
        if (line < 0) line = -line - 2
        jumpToItem(line.coerceIn(0, offsets.lastIndex))
    }
}

/**
 * Locked (read-only) viewer for code files, virtualized by line.
 *
 * Both earlier surfaces held the whole file in one text layout — first a
 * Compose paragraph, then a native selectable TextView — and on device a
 * long `.py` file still ghosted/stuttered while scrolling and the thumb
 * drag landed erratically, because every frame paid for a layout with
 * thousands of lines/spans. Here each line is a lazy item: only visible
 * lines compose and draw, scrolling is the lazy list's own, and the thumb
 * jumps by line index. Highlight spans are computed off the main thread
 * and baked into per-line [AnnotatedString]s there too. Long-pressing a
 * line copies it (a SelectionContainer over the lazy list cost scroll
 * frames), and nothing here can raise the keyboard while locked.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CodeViewer(
    text: String,
    extension: String,
    state: CodeViewerState,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val dark = colorScheme.background.luminance() < 0.5f
    val scope = rememberCoroutineScope()
    state.scope = scope

    val lines = remember(text) { text.split('\n') }
    val lineOffsets = remember(lines) {
        IntArray(lines.size).also { offsets ->
            var acc = 0
            for (i in lines.indices) {
                offsets[i] = acc
                acc += lines[i].length + 1
            }
        }
    }
    state.lineOffsets = lineOffsets

    // Plain lines first (instant), coloured lines replace them when the
    // off-main highlight pass finishes.
    val plainLines = remember(lines) { lines.map { AnnotatedString(it) } }
    val colouredLines by produceState<List<AnnotatedString>?>(
        initialValue = if (state.cachedText == text && state.cachedDark == dark) {
            state.cachedColoured
        } else {
            null
        },
        text,
        extension,
        dark,
    ) {
        value = withContext(Dispatchers.Default) {
            val spans = highlightCode(text, extension)
            if (spans.isEmpty()) {
                null
            } else {
                val perLine = Array(lines.size) {
                    mutableListOf<AnnotatedString.Range<SpanStyle>>()
                }
                for (span in spans) {
                    // A span may cross lines (block comment / triple-quoted
                    // string): clip it into each line it touches.
                    var line = lineOffsets.binarySearch(span.start)
                    if (line < 0) line = -line - 2
                    line = line.coerceIn(0, lines.lastIndex)
                    while (line <= lines.lastIndex) {
                        val lineStart = lineOffsets[line]
                        val lineEnd = lineStart + lines[line].length
                        if (lineStart >= span.end) break
                        val start = maxOf(span.start, lineStart) - lineStart
                        val end = minOf(span.end, lineEnd) - lineStart
                        if (end > start) {
                            perLine[line].add(
                                AnnotatedString.Range(
                                    SpanStyle(
                                        color = codeTokenColor(span.type, dark),
                                        fontStyle = if (
                                            span.type == CodeTokenType.COMMENT
                                        ) {
                                            FontStyle.Italic
                                        } else {
                                            null
                                        },
                                    ),
                                    start,
                                    end,
                                )
                            )
                        }
                        line++
                    }
                }
                lines.mapIndexed { index, line ->
                    if (perLine[index].isEmpty()) {
                        AnnotatedString(line)
                    } else {
                        AnnotatedString(line, perLine[index])
                    }
                }
            }
        }
    }
    if (colouredLines != null) {
        state.cachedText = text
        state.cachedDark = dark
        state.cachedColoured = colouredLines
    }
    val baseLines = colouredLines ?: plainLines
    val findMatches = state.findMatches
    val currentMatch = state.currentMatch
    val displayLines = remember(baseLines, findMatches, currentMatch) {
        if (findMatches.isEmpty()) {
            baseLines
        } else {
            val perLine = Array(lines.size) {
                mutableListOf<AnnotatedString.Range<SpanStyle>>()
            }
            for (match in findMatches) {
                var line = lineOffsets.binarySearch(match.first)
                if (line < 0) line = -line - 2
                line = line.coerceIn(0, lines.lastIndex)
                val lineStart = lineOffsets[line]
                val start = (match.first - lineStart).coerceIn(0, lines[line].length)
                val end = (match.last + 1 - lineStart).coerceIn(start, lines[line].length)
                if (end > start) {
                    perLine[line].add(
                        AnnotatedString.Range(
                            SpanStyle(
                                background = if (match == currentMatch) {
                                    androidx.compose.ui.graphics.Color(0xFFFF9800)
                                } else {
                                    androidx.compose.ui.graphics.Color(0x66FFEB3B)
                                },
                                color = if (match == currentMatch) {
                                    androidx.compose.ui.graphics.Color.Black
                                } else {
                                    androidx.compose.ui.graphics.Color.Unspecified
                                },
                            ),
                            start,
                            end,
                        )
                    )
                }
            }
            baseLines.mapIndexed { index, line ->
                if (perLine[index].isEmpty()) line
                else AnnotatedString(line.text, line.spanStyles + perLine[index])
            }
        }
    }

    LaunchedEffect(lines.size) {
        val pending = state.pendingFraction
        if (pending != null && pending > 0f && lines.size > 1) {
            state.pendingFraction = null
            state.listState.scrollToItem(
                (pending * (lines.size - 1)).roundToInt()
                    .coerceIn(0, lines.lastIndex)
            )
        }
    }

    val lineStyle = androidx.compose.runtime.remember(colorScheme) {
        TextStyle(
            color = colorScheme.onBackground,
            fontFamily = FontFamily.Monospace,
            fontSize = 16.sp,
            lineHeight = 23.sp,
        )
    }
    // SelectionContainer gives the native long-press selection handles
    // and copy/select-all popup, like edit mode, instead of silently
    // copying the whole line.
    SelectionContainer {
        LazyColumn(
            state = state.listState,
            modifier = modifier.background(colorScheme.background),
            contentPadding = PaddingValues(top = 8.dp, bottom = 8.dp),
        ) {
            itemsIndexed(
                displayLines,
                key = { index, _ -> index },
                contentType = { _, _ -> "line" },
            ) { _, line ->
                BasicText(
                    text = line,
                    style = lineStyle,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 32.dp),
                )
            }
        }
    }
}

/** Fast-scroll thumb for the locked code viewer (lazy line list). */
@Composable
fun CodeViewerFastScroll(
    state: CodeViewerState,
    modifier: Modifier = Modifier,
) {
    val listState = state.listState
    val layoutInfo = listState.layoutInfo
    val totalItems = layoutInfo.totalItemsCount
    val visibleItems = layoutInfo.visibleItemsInfo.size
    if (totalItems <= visibleItems || visibleItems == 0) return
    val indicator = listState.scrollIndicatorState
    val maxFirstIndex = (totalItems - visibleItems).coerceAtLeast(1)
    val fraction = if (
        indicator != null && indicator.contentSize > indicator.viewportSize
    ) {
        indicator.scrollOffset.toFloat() /
            (indicator.contentSize - indicator.viewportSize)
    } else {
        listState.firstVisibleItemIndex.toFloat() / maxFirstIndex
    }.coerceIn(0f, 1f)
    val thumbFraction = if (indicator != null && indicator.contentSize > 0) {
        indicator.viewportSize.toFloat() / indicator.contentSize
    } else {
        visibleItems.toFloat() / totalItems
    }
    FastScrollThumb(
        fraction = fraction,
        thumbFraction = thumbFraction,
        label = "${(fraction * 100).roundToInt()}%",
        onDragFraction = { f -> state.scrollToFraction(f) },
        modifier = modifier,
    )
}
