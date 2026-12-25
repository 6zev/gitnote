package io.github.wiiznokes.gitnote.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import android.content.ClipData
import android.content.ClipDescription
import android.widget.Toast
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import io.github.wiiznokes.gitnote.R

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
 * jumps by line index. Text is plain (syntax highlighting was removed
 * entirely); the only spans are find-in-file match backgrounds.
 * Long-pressing shows the native selection handles and copy/select-all
 * popup, and nothing here can raise the keyboard while locked.
 */
@Composable
fun CodeViewer(
    text: String,
    state: CodeViewerState,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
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

    // Select-all in the popup must cover the whole file, but the lazy
    // list only composes visible lines, so Compose's own select-all
    // stops at the viewport. The custom text toolbar below intercepts
    // select-all/copy: this flag paints every line as selected (also
    // while scrolling) and copy puts the full text on the clipboard.
    var allSelected by remember(text) { mutableStateOf(false) }

    val baseLines = remember(lines) { lines.map { AnnotatedString(it) } }
    val findMatches = state.findMatches
    val currentMatch = state.currentMatch
    val selectionBackground = colorScheme.primary.copy(alpha = 0.35f)
    val displayLines = remember(
        baseLines, findMatches, currentMatch, allSelected, selectionBackground
    ) {
        if (findMatches.isEmpty() && !allSelected) {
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
                val spans = if (allSelected && line.text.isNotEmpty()) {
                    listOf(
                        AnnotatedString.Range(
                            SpanStyle(background = selectionBackground),
                            0,
                            line.text.length,
                        )
                    ) + perLine[index]
                } else {
                    perLine[index]
                }
                if (spans.isEmpty()) line
                else AnnotatedString(line.text, line.spanStyles + spans)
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
    val defaultToolbar = LocalTextToolbar.current
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val copiedAllMessage = stringResource(R.string.copied_whole_file)
    val toolbar = remember(defaultToolbar, text) {
        object : TextToolbar {
            override val status: TextToolbarStatus
                get() = defaultToolbar.status

            override fun showMenu(
                rect: Rect,
                onCopyRequested: (() -> Unit)?,
                onPasteRequested: (() -> Unit)?,
                onCutRequested: (() -> Unit)?,
                onSelectAllRequested: (() -> Unit)?,
            ) {
                defaultToolbar.showMenu(
                    rect = rect,
                    onCopyRequested = onCopyRequested?.let { copy ->
                        {
                            if (allSelected) {
                                scope.launch {
                                    clipboard.setClipEntry(
                                        ClipEntry(
                                            ClipData(
                                                ClipDescription(
                                                    "note",
                                                    arrayOf(
                                                        ClipDescription
                                                            .MIMETYPE_TEXT_PLAIN
                                                    ),
                                                ),
                                                ClipData.Item(text),
                                            )
                                        )
                                    )
                                }
                                Toast.makeText(
                                    context,
                                    copiedAllMessage,
                                    Toast.LENGTH_SHORT,
                                ).show()
                            } else {
                                copy()
                            }
                        }
                    },
                    onPasteRequested = onPasteRequested,
                    onCutRequested = onCutRequested,
                    onSelectAllRequested = onSelectAllRequested?.let { selectAll ->
                        {
                            allSelected = true
                            // Keep the native visible selection/handles and
                            // popup; the flag extends it to the whole file.
                            selectAll()
                        }
                    },
                )
            }

            override fun hide() = defaultToolbar.hide()
        }
    }
    // Tapping the text or long-pressing to start a new selection clears
    // the whole-file selection; scrolling does not. Observed in the
    // Initial pass without consuming, so selection/scroll gestures are
    // untouched.
    val viewConfiguration = LocalViewConfiguration.current
    val clearAllSelected = Modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val down = awaitPointerEvent(PointerEventPass.Initial)
                    .changes.firstOrNull { it.pressed } ?: continue
                val downTime = down.uptimeMillis
                val downPosition = down.position
                var cleared = false
                var lastUptime = downTime
                while (true) {
                    // A stationary long press produces no move events, so
                    // time out at the long-press threshold to clear then.
                    val remaining = if (cleared) {
                        Long.MAX_VALUE
                    } else {
                        (downTime + viewConfiguration.longPressTimeoutMillis -
                            lastUptime).coerceAtLeast(1)
                    }
                    val event = withTimeoutOrNull(remaining) {
                        awaitPointerEvent(PointerEventPass.Initial)
                    }
                    if (event == null) {
                        allSelected = false
                        cleared = true
                        continue
                    }
                    val change = event.changes.firstOrNull {
                        it.id == down.id
                    } ?: break
                    lastUptime = change.uptimeMillis
                    if (!change.pressed) {
                        // Quick tap clears; a long press already cleared.
                        if (!cleared) allSelected = false
                        break
                    }
                    val moved = (change.position - downPosition).getDistance() >
                        viewConfiguration.touchSlop
                    if (moved) break
                }
            }
        }
    }
    // SelectionContainer gives the native long-press selection handles
    // and copy/select-all popup, like edit mode, instead of silently
    // copying the whole line.
    CompositionLocalProvider(LocalTextToolbar provides toolbar) {
    SelectionContainer {
        LazyColumn(
            state = state.listState,
            modifier = modifier
                .background(colorScheme.background)
                .then(clearAllSelected),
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
