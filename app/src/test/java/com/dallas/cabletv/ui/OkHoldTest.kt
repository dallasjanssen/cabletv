package com.dallas.cabletv.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class OkHoldTest {
    private val ok = OkHold()

    @Test
    fun aShortPressClicksOnRelease() {
        assertEquals(OkHold.Result.None, ok.down(0))
        assertEquals(OkHold.Result.Click, ok.up())
    }

    @Test
    fun aHoldActsOnceAndItsReleaseDoesNotClick() {
        ok.down(0)
        assertEquals(OkHold.Result.Hold, ok.down(1))
        assertEquals(OkHold.Result.None, ok.down(2))
        assertEquals(OkHold.Result.None, ok.up())
    }

    @Test
    fun aPressThatBeganElsewhereDoesNothing() {
        assertEquals(OkHold.Result.None, ok.down(3))
        assertEquals(OkHold.Result.None, ok.up())
    }

    @Test
    fun aPressAfterAHoldClicksAgain() {
        ok.down(0)
        ok.down(1)
        ok.up()
        ok.down(0)
        assertEquals(OkHold.Result.Click, ok.up())
    }
}
