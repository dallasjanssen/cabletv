package com.dallas.cabletv.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/** Strips along the sides of the screen, in pixels, that belong to the phone's own gestures. */
data class SwipeEdges(val left: Float, val top: Float, val right: Float, val bottom: Float)

/**
 * Which way a finished swipe changes the channel: 1 for up, the next channel, like Up on a remote,
 * and -1 for down. 0 when it was too short, mostly sideways, or began at an edge where the phone has
 * its own gestures.
 */
fun channelSwipe(
    startX: Float, startY: Float, endX: Float, endY: Float,
    width: Float, height: Float, edges: SwipeEdges, threshold: Float
): Int {
    if (startX < edges.left || startX > width - edges.right) return 0
    if (startY < edges.top || startY > height - edges.bottom) return 0
    val dx = endX - startX
    val dy = endY - startY
    if (abs(dy) < threshold || abs(dy) < abs(dx) * 1.5f) return 0
    return if (dy < 0f) 1 else -1
}

/** How far a double tap skips: back on the left third, forward on the right third, 0 in the middle. */
fun doubleTapSkip(x: Float, width: Float, skipMs: Long = 10_000L): Long = when {
    width <= 0f -> 0L
    x < width / 3f -> -skipMs
    x > width * 2f / 3f -> skipMs
    else -> 0L
}

/** Where a finger at [x] points on a seek bar whose line starts and ends [inset] inside its touch area. */
fun seekFraction(x: Float, width: Float, inset: Float): Float {
    val line = width - inset * 2f
    if (line <= 0f) return 0f
    return ((x - inset) / line).coerceIn(0f, 1f)
}

/** The time [fraction] of the way through. It stops a second short of the end, so a drag does not finish the title. */
fun seekTarget(fraction: Float, durationMs: Long): Long {
    if (durationMs <= 0L) return 0L
    return (durationMs * fraction.coerceIn(0f, 1f).toDouble()).toLong().coerceIn(0L, (durationMs - 1_000L).coerceAtLeast(0L))
}

/** True when the phone is held upright. [degrees] is how far it is turned, or -1 when it lies flat. */
fun heldUpright(degrees: Int): Boolean = degrees in 0..30 || degrees in 330..359

/**
 * Taps and swipes on the picture. A swipe moves the channel once, when the finger lifts. Without
 * [onDoubleTap] a tap counts at once, instead of waiting to see if a second one follows.
 */
@Composable
fun Modifier.pictureGestures(
    onTap: () -> Unit,
    onDoubleTap: ((x: Float, width: Float) -> Unit)? = null,
    onSwipe: ((Int) -> Unit)? = null
): Modifier {
    val tap by rememberUpdatedState(onTap)
    val double by rememberUpdatedState(onDoubleTap)
    val swipe by rememberUpdatedState(onSwipe)
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val system = WindowInsets.systemGestures
    val edges by rememberUpdatedState(
        with(density) {
            // Phones that report no gesture strips still get a small one.
            val least = 24.dp.toPx()
            SwipeEdges(
                left = maxOf(least, system.getLeft(density, direction).toFloat()),
                top = maxOf(least, system.getTop(density).toFloat()),
                right = maxOf(least, system.getRight(density, direction).toFloat()),
                bottom = maxOf(least, system.getBottom(density).toFloat())
            )
        }
    )
    return this
        .pointerInput(onDoubleTap != null) {
            detectTapGestures(
                onDoubleTap = if (double == null) null else { at: Offset -> double?.invoke(at.x, size.width.toFloat()) },
                onTap = { tap() }
            )
        }
        .pointerInput(onSwipe != null) {
            if (swipe == null) return@pointerInput
            val threshold = 56.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var last = down.position
                var fingers = 1
                val moved = awaitVerticalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() } ?: return@awaitEachGesture
                last = moved.position
                val lifted = verticalDrag(moved.id) { change ->
                    fingers = maxOf(fingers, currentEvent.changes.count { it.pressed })
                    last = change.position
                    change.consume()
                }
                // A pinch, or a gesture the phone took over, is not a swipe.
                if (!lifted || fingers > 1) return@awaitEachGesture
                val step = channelSwipe(
                    down.position.x, down.position.y, last.x, last.y,
                    size.width.toFloat(), size.height.toFloat(), edges, threshold
                )
                if (step != 0) swipe?.invoke(step)
            }
        }
}

/** Keeps taps on a panel's empty parts from reaching the picture behind it. */
fun Modifier.keepTaps(): Modifier = pointerInput(Unit) { detectTapGestures { } }
