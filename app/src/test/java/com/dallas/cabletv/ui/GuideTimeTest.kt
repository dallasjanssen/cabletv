package com.dallas.cabletv.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class GuideTimeTest {
    private val hour = 60 * 60_000L
    private val newYork = TimeZone.getTimeZone("America/New_York")
    private val india = TimeZone.getTimeZone("Asia/Kolkata")

    private fun at(zone: TimeZone, month: Int, day: Int, h: Int, m: Int = 0): Long =
        Calendar.getInstance(zone).apply {
            clear()
            set(2027, month - 1, day, h, m)
        }.timeInMillis

    @Test
    fun tonightIsSevenOnTheLocalClock() {
        assertEquals(at(newYork, 1, 5, 19), tonightStart(at(newYork, 1, 5, 9, 12), newYork))
        assertEquals(at(india, 1, 5, 19), tonightStart(at(india, 1, 5, 18, 59), india))
    }

    @Test
    fun tonightIsGoneOnceItHasPassed() {
        assertNull(tonightStart(at(newYork, 1, 5, 19), newYork))
        assertNull(tonightStart(at(newYork, 1, 5, 23, 30), newYork))
    }

    @Test
    fun tonightIsStillSevenOnTheDaysTheClocksChange() {
        // Spring forward and fall back in 2027.
        assertEquals(at(newYork, 3, 14, 19), tonightStart(at(newYork, 3, 14, 0, 30), newYork))
        assertEquals(at(newYork, 11, 7, 19), tonightStart(at(newYork, 11, 7, 0, 30), newYork))
    }

    @Test
    fun tomorrowKeepsTheClockTimeAcrossAClockChange() {
        val spring = at(newYork, 3, 13, 20, 15)
        assertEquals(at(newYork, 3, 14, 20, 15), sameTimeTomorrow(spring, newYork))
        assertEquals(23 * hour, sameTimeTomorrow(spring, newYork) - spring)
        val fall = at(newYork, 11, 6, 20, 15)
        assertEquals(at(newYork, 11, 7, 20, 15), sameTimeTomorrow(fall, newYork))
        assertEquals(25 * hour, sameTimeTomorrow(fall, newYork) - fall)
    }

    @Test
    fun windowStartsOnTheLocalHalfHourInsideTheGuide() {
        val t = at(india, 1, 5, 20, 47)
        assertEquals(at(india, 1, 5, 20, 30), windowFor(t, india, 0L, Long.MAX_VALUE))
        assertEquals(at(india, 1, 5, 18), windowFor(t, india, 0L, at(india, 1, 5, 18)))
        assertEquals(at(india, 1, 5, 22), windowFor(t, india, at(india, 1, 5, 22), Long.MAX_VALUE))
    }

    @Test
    fun jumpsStopAtBothEndsOfTheGuide() {
        assertEquals(13 * hour, jumpWindow(10 * hour, 3 * hour, 0L, 20 * hour))
        assertEquals(20 * hour, jumpWindow(19 * hour, 3 * hour, 0L, 20 * hour))
        assertEquals(7 * hour, jumpWindow(10 * hour, -3 * hour, 0L, 20 * hour))
        assertEquals(0L, jumpWindow(hour, -3 * hour, 0L, 20 * hour))
    }

    @Test
    fun jumpingForwardFromPastTheEndDoesNotGoBack() {
        assertEquals(21 * hour, jumpWindow(21 * hour, 3 * hour, 0L, 20 * hour))
        assertEquals(18 * hour, jumpWindow(21 * hour, -3 * hour, 0L, 20 * hour))
    }

    @Test
    fun highlightKeepsItsPlaceAcrossTheScreen() {
        assertEquals(4 * hour, anchorAfterJump(2 * hour, hour, 3 * hour, 2 * hour))
        // A time already off the left or right edge comes back inside the window.
        assertEquals(3 * hour, anchorAfterJump(0L, hour, 3 * hour, 2 * hour))
        assertEquals(5 * hour - 1, anchorAfterJump(9 * hour, hour, 3 * hour, 2 * hour))
    }

    @Test
    fun onlyOtherDaysAreMarked() {
        val now = at(newYork, 1, 5, 12)
        assertNull(dayMark(at(newYork, 1, 5, 23, 30), now, newYork))
        assertEquals("Wed", dayMark(at(newYork, 1, 6, 0), now, newYork))
        assertEquals("Mon", dayMark(at(newYork, 1, 4, 23, 30), now, newYork))
    }
}
