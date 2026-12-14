package io.github.wiiznokes.gitnote.ui.component

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private val HIT_WIDTH = 32.dp
private val MIN_THUMB_HEIGHT = 40.dp
private val MAX_THUMB_HEIGHT = 112.dp

/**
 * Draggable fast-scroll thumb: a slim floating pill on the right edge,
 * positioned by [fraction] (0 = start, 1 = end) and sized by
 * [thumbFraction] (the visible share of the content). Tap or drag anywhere
 * in the hit area to jump; while dragging, [label] (percent) is shown in a
 * bubble next to the thumb.
 *
 * There is deliberately no full-height track line: the first version drew
 * one plus a large solid thumb, which read as a heavy stripe down the
 * editor. Idle, the pill is narrow and translucent; it widens, fills with
 * the primary colour and shows grip marks only while dragged.
 *
 * The caller owns what the fraction means: the editor maps it to a caret
 * offset, the locked preview and the note grid/list map it to their real
 * scroll states.
 */
@Composable
fun FastScrollThumb(
    fraction: Float,
    label: String?,
    onDragFraction: (Float) -> Unit,
    modifier: Modifier = Modifier,
    thumbFraction: Float = 0.12f,
    onDragStart: () -> Unit = {},
) {
    var dragging by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val thumbWidth by animateDpAsState(
        targetValue = if (dragging) 12.dp else 6.dp,
        label = "fastScrollThumbWidth",
    )
    val thumbAlpha by animateFloatAsState(
        targetValue = if (dragging) 1f else 0.45f,
        label = "fastScrollThumbAlpha",
    )

    BoxWithConstraints(
        modifier = modifier
            .fillMaxHeight()
            .width(HIT_WIDTH)
            .padding(vertical = 6.dp),
    ) {
        val trackHeightPx = with(density) { maxHeight.toPx() }
        val thumbHeight = (maxHeight * thumbFraction.coerceIn(0.02f, 1f))
            .coerceIn(MIN_THUMB_HEIGHT, MAX_THUMB_HEIGHT)
            .coerceAtMost(maxHeight)
        val thumbHeightPx = with(density) { thumbHeight.toPx() }
        val travelPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)

        fun fractionForY(y: Float): Float =
            ((y - thumbHeightPx / 2f) / travelPx).coerceIn(0f, 1f)

        // faint track, only while dragging: enough to aim at, gone at rest
        if (dragging) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 5.dp)
                    .fillMaxHeight()
                    .width(2.dp)
                    .alpha(0.18f)
                    .background(
                        MaterialTheme.colorScheme.onSurface,
                        RoundedCornerShape(1.dp),
                    )
            )
        }

        // gesture layer over the whole hit area
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(HIT_WIDTH)
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        onDragStart()
                        onDragFraction(fractionForY(offset.y))
                    }
                }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = { offset ->
                            dragging = true
                            onDragStart()
                            onDragFraction(fractionForY(offset.y))
                        },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                    ) { change, _ ->
                        change.consume()
                        onDragFraction(fractionForY(change.position.y))
                    }
                }
        )

        val thumbOffsetY = (fraction.coerceIn(0f, 1f) * travelPx).roundToInt()
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 3.dp)
                .offset { IntOffset(0, thumbOffsetY) }
                .size(width = thumbWidth, height = thumbHeight)
                .alpha(thumbAlpha)
                .shadow(
                    elevation = if (dragging) 6.dp else 2.dp,
                    shape = RoundedCornerShape(percent = 50),
                )
                .background(
                    color = if (dragging) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    shape = RoundedCornerShape(percent = 50),
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (dragging) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    repeat(3) {
                        Box(
                            modifier = Modifier
                                .size(width = 4.dp, height = 2.dp)
                                .alpha(0.85f)
                                .background(
                                    MaterialTheme.colorScheme.onPrimary,
                                    RoundedCornerShape(1.dp),
                                )
                        )
                    }
                }
            }
        }

        if (dragging && label != null) {
            val bubbleOffsetY = (
                thumbOffsetY + thumbHeightPx / 2f -
                    with(density) { 16.dp.toPx() }
                ).roundToInt().coerceAtLeast(0)
            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset {
                        IntOffset(
                            x = with(density) { (-42).dp.roundToPx() },
                            y = bubbleOffsetY,
                        )
                    }
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                        shape = RoundedCornerShape(percent = 50),
                    ),
                shape = RoundedCornerShape(percent = 50),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                shadowElevation = 6.dp,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
    }
}
