package io.github.wiiznokes.gitnote.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private val THUMB_HEIGHT = 56.dp
private val HIT_WIDTH = 28.dp

/**
 * Draggable fast-scroll thumb for a long file: a slim track on the right
 * edge, a thumb positioned by [fraction] (0 = start, 1 = end), tap or
 * drag anywhere on the track to jump. While dragging, [label] (percent /
 * line) is shown in a bubble next to the thumb.
 *
 * The caller owns what the fraction means: the editor maps it to a caret
 * offset (the controlled TextField exposes no scroll state, and moving
 * the caret is what brings that part of the file into view), the locked
 * markdown preview maps it to its real ScrollState.
 */
@Composable
fun FastScrollThumb(
    fraction: Float,
    label: String?,
    onDragFraction: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onDragStart: () -> Unit = {},
) {
    var dragging by remember { mutableStateOf(false) }
    val density = LocalDensity.current

    BoxWithConstraints(
        modifier = modifier
            .fillMaxHeight()
            .width(HIT_WIDTH)
            .padding(vertical = 8.dp),
    ) {
        val trackHeightPx = with(density) { maxHeight.toPx() }
        val thumbHeightPx = with(density) { THUMB_HEIGHT.toPx() }
        val travelPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)

        fun fractionForY(y: Float): Float =
            ((y - thumbHeightPx / 2f) / travelPx).coerceIn(0f, 1f)

        // track
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxHeight()
                .width(4.dp)
                .alpha(if (dragging) 0.35f else 0.15f)
                .background(
                    MaterialTheme.colorScheme.onSurface,
                    RoundedCornerShape(2.dp),
                )
        )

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
                .align(Alignment.TopCenter)
                .offset { IntOffset(0, thumbOffsetY) }
                .size(width = if (dragging) 12.dp else 8.dp, height = THUMB_HEIGHT)
                .alpha(if (dragging) 0.95f else 0.55f)
                .background(
                    MaterialTheme.colorScheme.primary,
                    RoundedCornerShape(6.dp),
                )
        )

        if (dragging && label != null) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset {
                        IntOffset(
                            x = with(density) { (-36).dp.roundToPx() },
                            y = thumbOffsetY,
                        )
                    },
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shadowElevation = 4.dp,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
    }
}
