package com.dallas.cabletv.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchGesturesTest {
    private val edges = SwipeEdges(24f, 24f, 24f, 48f)

    private fun swipe(x0: Float, y0: Float, x1: Float, y1: Float) =
        channelSwipe(x0, y0, x1, y1, 400f, 800f, edges, 56f)

    @Test fun upIsTheNextChannelAndDownThePrevious() {
        assertEquals(1, swipe(200f, 500f, 210f, 380f))
        assertEquals(-1, swipe(200f, 300f, 190f, 420f))
    }

    @Test fun shortOrSidewaysMovesDoNothing() {
        assertEquals(0, swipe(200f, 400f, 200f, 350f))
        assertEquals(0, swipe(100f, 400f, 300f, 300f))
        assertEquals(0, swipe(200f, 400f, 200f, 400f))
    }

    @Test fun swipesFromThePhonesOwnEdgesAreIgnored() {
        assertEquals(0, swipe(200f, 10f, 200f, 300f))
        assertEquals(0, swipe(200f, 790f, 200f, 400f))
        assertEquals(0, swipe(10f, 500f, 10f, 300f))
        assertEquals(0, swipe(390f, 500f, 390f, 300f))
    }

    @Test fun doubleTapSkipsByThird() {
        assertEquals(-10_000L, doubleTapSkip(50f, 300f))
        assertEquals(0L, doubleTapSkip(150f, 300f))
        assertEquals(10_000L, doubleTapSkip(250f, 300f))
        assertEquals(0L, doubleTapSkip(0f, 0f))
    }

    @Test fun seekFractionFollowsTheLineNotTheTouchArea() {
        assertEquals(0f, seekFraction(5f, 220f, 10f), 0f)
        assertEquals(0.5f, seekFraction(110f, 220f, 10f), 0.001f)
        assertEquals(1f, seekFraction(400f, 220f, 10f), 0f)
        assertEquals(0f, seekFraction(5f, 10f, 10f), 0f)
    }

    @Test fun seekTargetStopsBeforeTheEnd() {
        assertEquals(0L, seekTarget(0.5f, 0L))
        assertEquals(30_000L, seekTarget(0.5f, 60_000L))
        assertEquals(59_000L, seekTarget(1f, 60_000L))
        assertEquals(0L, seekTarget(1f, 500L))
    }

    @Test fun uprightIsNearZeroDegrees() {
        assertTrue(heldUpright(0))
        assertTrue(heldUpright(345))
        assertFalse(heldUpright(90))
        assertFalse(heldUpright(270))
        assertFalse(heldUpright(-1))
    }
}
