package io.github.wiiznokes.gitnote.ui.component

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private class ThumbActivity {
    var fraction: Float = Float.NaN
    var dragging: Boolean = false
    var pressed: Boolean = false
}

private val HIT_WIDTH = 28.dp
private val MIN_THUMB_HEIGHT = 48.dp
private val MAX_THUMB_HEIGHT = 72.dp

/** MT Manager-style neutral grey, independent of the app accent colour. */
private val THUMB_COLOR = Color(0xFF8E8E93)
private val BUBBLE_COLOR = Color(0xFF3A3A3C)

/** How long the thumb stays visible after scrolling/touching stops. */
private const val AUTO_HIDE_DELAY_MS = 1_200L

/**
 * Draggable fast-scroll thumb in the MT Manager style: a slim neutral-grey
 * pill flush with the right edge, no track line, no grip marks, positioned
 * by [fraction] (0 = start, 1 = end) and sized by [thumbFraction] (the
 * visible share of the content, clamped to a short pill).
 *
 * It auto-hides: visible while the content is moving (fraction changing),
 * while the hit area is touched, and while dragged; about a second after
 * everything stops it fades out completely. The hit area itself never
 * goes away, so pressing or dragging along the right edge still jumps /
 * fast-scrolls while the thumb is invisible, and touching it brings the
 * thumb back. While dragging, [label] (percent) shows in a neutral bubble.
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
    onDragEnd: () -> Unit = {},
) {
    var dragging by remember { mutableStateOf(false) }
    // While dragging, the thumb follows the finger, not the content's
    // estimated fraction: lazy layouts estimate total height from measured
    // items, so the content fraction jumps around mid-drag and the thumb
    // fought the finger (bubble % not matching where the thumb sat).
    var dragFraction by remember { mutableStateOf(0f) }
    // Drag events arrive faster than the content can follow (each one used
    // to move the caret and relayout a highlighted file): coalesce them to
    // meaningful fraction steps, always delivering the final position.
    val dragGate = remember { DragGate() }
    fun sendDragFraction(f: Float, force: Boolean = false) {
        dragFraction = f
        val now = System.currentTimeMillis()
        dragGate.pending = f
        if (force || abs(f - dragGate.lastSent) >= 0.0015f ||
            now - dragGate.lastSentAt >= 32
        ) {
            dragGate.lastSent = f
            dragGate.lastSentAt = now
            onDragFraction(f)
        }
    }
    var pressed by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(true) }
    val density = LocalDensity.current

    // Show on any movement or touch, fade out once idle. Movement only
    // stamps the time (a fling changes fraction every frame; restarting a
    // delay effect per frame was wasted work on the scroll path), and one
    // polling loop hides the thumb once it has been idle long enough.
    var lastMoveAt by remember {
        mutableLongStateOf(System.currentTimeMillis())
    }
    // The thumb recomposes when fraction moves anyway; stamping the time
    // here avoids restarting an effect on every scroll frame. Only an
    // actual movement/touch change counts: the hide loop flipping
    // `visible` also recomposes, and must not resurrect the thumb.
    val lastSeen = remember { ThumbActivity() }
    SideEffect {
        if (lastSeen.fraction != fraction ||
            lastSeen.dragging != dragging ||
            lastSeen.pressed != pressed
        ) {
            lastSeen.fraction = fraction
            lastSeen.dragging = dragging
            lastSeen.pressed = pressed
            lastMoveAt = System.currentTimeMillis()
            if (!visible) visible = true
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(200)
            if (!dragging && !pressed &&
                System.currentTimeMillis() - lastMoveAt >= AUTO_HIDE_DELAY_MS
            ) {
                visible = false
            }
        }
    }

    val thumbWidth by animateDpAsState(
        targetValue = if (dragging) 10.dp else 6.dp,
        animationSpec = tween(durationMillis = 150),
        label = "fastScrollThumbWidth",
    )
    val thumbAlpha by animateFloatAsState(
        targetValue = when {
            dragging -> 0.9f
            visible -> 0.55f
            else -> 0f
        },
        animationSpec = tween(durationMillis = 250),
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

        // Gesture layer over the whole hit area. It stays active while the
        // thumb is faded out: tap to jump, drag to fast-scroll. The first
        // pointerInput only observes touch down/up (never consumes) so a
        // press on the invisible thumb reveals it immediately, before the
        // drag threshold or tap release.
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(HIT_WIDTH)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val nowPressed = event.changes.any { it.pressed }
                            if (pressed != nowPressed) pressed = nowPressed
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        onDragStart()
                        sendDragFraction(fractionForY(offset.y), force = true)
                        onDragEnd()
                    }
                }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = { offset ->
                            dragging = true
                            onDragStart()
                            sendDragFraction(fractionForY(offset.y), force = true)
                        },
                        onDragEnd = {
                            dragging = false
                            sendDragFraction(dragGate.pending, force = true)
                            onDragEnd()
                        },
                        onDragCancel = {
                            dragging = false
                            onDragEnd()
                        },
                    ) { change, _ ->
                        change.consume()
                        sendDragFraction(fractionForY(change.position.y))
                    }
                }
        )

        val displayFraction = if (dragging) dragFraction else fraction
        val thumbOffsetY = (displayFraction.coerceIn(0f, 1f) * travelPx)
            .roundToInt()
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 2.dp)
                .offset { IntOffset(0, thumbOffsetY) }
                .size(width = thumbWidth, height = thumbHeight)
                .alpha(thumbAlpha)
                .shadow(
                    elevation = if (dragging) 3.dp else 1.dp,
                    shape = RoundedCornerShape(percent = 50),
                )
                .background(
                    color = THUMB_COLOR,
                    shape = RoundedCornerShape(percent = 50),
                )
        )

        if (dragging && label != null) {
            val bubbleOffsetY = (
                thumbOffsetY + thumbHeightPx / 2f -
                    with(density) { 16.dp.toPx() }
                ).roundToInt().coerceAtLeast(0)
            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .wrapContentWidth(Alignment.End, unbounded = true)
                    .offset {
                        IntOffset(
                            x = with(density) { (-40).dp.roundToPx() },
                            y = bubbleOffsetY,
                        )
                    },
                shape = RoundedCornerShape(percent = 50),
                color = BUBBLE_COLOR,
                contentColor = Color.White,
                shadowElevation = 4.dp,
            ) {
                Text(
                    text = "${(dragFraction * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
    }
}


private class DragGate {
    var lastSent: Float = -1f
    var lastSentAt: Long = 0L
    var pending: Float = 0f
}
