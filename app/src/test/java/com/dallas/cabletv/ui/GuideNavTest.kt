package com.dallas.cabletv.ui

import com.dallas.cabletv.data.Program
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GuideNavTest {
    private val min = 60_000L
    private val slot = 30 * min
    private val hour = 60 * min

    @Test
    fun overlappingShowsSitSideBySide() {
        val cells = guideCells(
            listOf(
                Program("A", 0L, hour + 5 * min),
                Program("B", hour, 2 * hour),
                Program("Inside B", hour + 10 * min, hour + 20 * min)
            )
        )
        assertEquals(listOf("A", "B", "Inside B"), cells.map { it.program.title })
        assertEquals(hour, cells[0].end)
        assertEquals(hour + 10 * min, cells[1].end)
        assertEquals(hour + 20 * min, cells[2].end)
    }

    @Test
    fun rightReachesAShowThatStartsBeforeThePreviousEnds() {
        val cells = guideCells(listOf(Program("A", 0L, hour + 5 * min), Program("B", hour, 2 * hour)))
        val step = stepRight(cells, 0, windowStart = 0L, span = 2 * hour, lastWindow = 10 * hour)
        assertEquals(hour, step?.start)
        assertEquals(0L, step?.windowStart)
    }

    @Test
    fun rightFromALongShowJumpsToTheNextOne() {
        val cells = guideCells(listOf(Program("Film", 0L, 5 * hour), Program("News", 5 * hour, 6 * hour)))
        val step = stepRight(cells, 0, windowStart = 0L, span = 2 * hour, lastWindow = 10 * hour)
        assertEquals(5 * hour, step?.start)
        // Moved on just far enough that the news starts in the last half hour of the window.
        assertEquals(3 * hour + slot, step?.windowStart)
    }

    @Test
    fun rightReachesEveryLaterShowWhenTheWindowStartsInsideALongOne() {
        // The reported case: a 7 to 9 PM show, then half-hour shows, with a one hour window (narrow phone).
        val cells = guideCells(
            listOf(
                Program("Long", 0L, 2 * hour),
                Program("Next", 2 * hour, 2 * hour + slot),
                Program("After", 2 * hour + slot, 3 * hour)
            )
        )
        // Right from the long show moves the window on so "Next" (9 PM) is inside it.
        val first = stepRight(cells, 0, windowStart = 0L, span = hour, lastWindow = 48 * hour)
        assertEquals(2 * hour, first?.start)
        assertEquals(hour + slot, first?.windowStart)
        // Right again reaches "After", which starts after the window's first half hour.
        val second = stepRight(cells, 1, windowStart = hour + slot, span = hour, lastWindow = 48 * hour)
        assertEquals(2 * hour + slot, second?.start)
        assertEquals(2 * hour, second?.windowStart)
        // Left from "Next" brings the window back to the long show.
        val back = stepLeft(cells, 1, windowStart = hour + slot, earliest = -10 * hour)
        assertEquals(0L, back.start)
        assertEquals(0L, back.windowStart)
    }

    @Test
    fun rightStopsAtTheEndOfTheGuide() {
        val cells = guideCells(listOf(Program("A", 0L, hour), Program("B", 20 * hour, 21 * hour)))
        assertNull(stepRight(cells, 0, windowStart = 0L, span = 2 * hour, lastWindow = 10 * hour))
        assertNull(stepRight(cells, 1, windowStart = 0L, span = 2 * hour, lastWindow = 30 * hour))
    }

    @Test
    fun leftFromAShowThatStartedBeforeTheWindowGoesToThePreviousShow() {
        val cells = guideCells(listOf(Program("Early", 0L, hour), Program("Film", hour, 5 * hour)))
        val step = stepLeft(cells, 1, windowStart = 4 * hour, earliest = -10 * hour)
        assertEquals(0L, step.start)
        assertEquals(0L, step.windowStart)
    }

    @Test
    fun leftWithNothingEarlierGoesToTheChannelName() {
        val cells = guideCells(listOf(Program("Old", -20 * hour, -12 * hour), Program("Film", -12 * hour, 5 * hour)))
        val step = stepLeft(cells, 1, windowStart = 4 * hour, earliest = -10 * hour)
        assertNull(step.start)
        assertEquals(4 * hour, step.windowStart)
        assertNull(stepLeft(cells, 0, windowStart = 4 * hour, earliest = -30 * hour).start)
    }

    @Test
    fun cellAtPrefersTheShowOnThenTheNextOne() {
        val cells = guideCells(listOf(Program("A", 0L, hour), Program("B", 2 * hour, 3 * hour)))
        assertEquals(0, cellIndexAt(cells, 30 * min, 0L, 2 * hour))
        assertEquals(1, cellIndexAt(cells, hour + 10 * min, 0L, 2 * hour + slot))
        // A gap at that time with nothing later in the window falls back to the show before it.
        assertEquals(0, cellIndexAt(cells, hour + 10 * min, 0L, 2 * hour))
        assertEquals(-1, cellIndexAt(cells, 4 * hour, 3 * hour + slot, 5 * hour))
    }

    @Test
    fun slotsFollowTheLocalClock() {
        val offset = 5 * hour + 45 * min
        // 10:00 UTC is 15:45 in a +05:45 zone, so the window starts at 15:30 local, 09:45 UTC.
        assertEquals(9 * hour + 45 * min, localSlotStart(10 * hour, offset))
        assertEquals(10 * hour, localSlotStart(10 * hour + 10 * min, 0L))
        assertEquals(-slot, localSlotStart(-1L, 0L))
    }

    @Test
    fun numberPadKeysTypeDigits() {
        assertEquals(0, digitOf(7))
        assertEquals(9, digitOf(16))
        assertEquals(5, digitOf(149))
        assertNull(digitOf(19))
    }
}

class HoldUpJumpTest {
    private val up = android.view.KeyEvent.KEYCODE_DPAD_UP
    private val down = android.view.KeyEvent.KEYCODE_DPAD_DOWN

    @org.junit.Test
    fun aSingleUpStaysOnTheRows() {
        org.junit.Assert.assertFalse(holdUpJumpsToHeader(up, 0))
        org.junit.Assert.assertFalse(holdUpJumpsToHeader(up, HOLD_UP_REPEATS - 1))
    }

    @org.junit.Test
    fun aHeldUpReachesTheHeader() {
        org.junit.Assert.assertTrue(holdUpJumpsToHeader(up, HOLD_UP_REPEATS))
        org.junit.Assert.assertTrue(holdUpJumpsToHeader(up, 40))
    }

    @org.junit.Test
    fun holdingDownNeverJumps() {
        org.junit.Assert.assertFalse(holdUpJumpsToHeader(down, 40))
    }
}

class GuideLeftTest {
    private val hour = 3_600_000L
    private val cells = guideCells(
        listOf(Program("Earlier", hour, 2 * hour), Program("Now", 2 * hour, 3 * hour), Program("Later", 3 * hour, 4 * hour))
    )
    private val now = 2 * hour + 1

    private fun left(index: Int?, catchup: Boolean = false, repeat: Int = 0) = guideLeft(cells, index, now, catchup, repeat)

    @org.junit.Test
    fun theShowOnNowGoesStraightToTheChannelName() {
        assertEquals(GuideLeft.ChannelName, left(1))
        assertEquals(GuideLeft.ChannelName, left(1, repeat = 3))
    }

    @org.junit.Test
    fun withCatchupAShortPressWaitsAndAHoldWalksBack() {
        assertEquals(GuideLeft.OnRelease, left(1, catchup = true))
        assertEquals(GuideLeft.Earlier, left(1, catchup = true, repeat = 1))
    }

    @org.junit.Test
    fun laterAndEarlierShowsStepBack() {
        assertEquals(GuideLeft.Earlier, left(2))
        assertEquals(GuideLeft.Earlier, left(2, catchup = true, repeat = 2))
        assertEquals(GuideLeft.Earlier, left(0, catchup = true))
    }

    @org.junit.Test
    fun onlyAFreshPressOnTheNameOpensCategories() {
        assertEquals(GuideLeft.Categories, left(null))
        assertEquals(GuideLeft.Stay, left(null, repeat = 1))
    }

    @org.junit.Test
    fun aLongShowAroundANestedOneCountsAsOnNow() {
        val nested = guideCells(listOf(Program("Long", 0L, 3 * hour), Program("Short", hour, hour + 1)))
        assertEquals(GuideLeft.ChannelName, guideLeft(nested, 0, now, false, 0))
    }
}

class CategoryOrderTest {
    @org.junit.Test
    fun pinnedCategoriesFollowTheFixedOnes() {
        assertEquals(
            listOf(GROUP_FAVORITES, GROUP_RECENT, GROUP_ALL, "Movies", "Sports", "Kids", "News"),
            categoryItems(listOf("Kids", "Movies", "News", "Sports"), setOf("Sports", "Movies", "Gone"))
        )
    }

    @org.junit.Test
    fun withoutPinsTheListIsUnchanged() {
        assertEquals(
            listOf(GROUP_FAVORITES, GROUP_RECENT, GROUP_ALL, "Kids", "News"),
            categoryItems(listOf("Kids", "News", "Kids"))
        )
    }

    @org.junit.Test
    fun theFixedOnesDoNotMoveOrRepeat() {
        assertEquals(
            listOf(GROUP_FAVORITES, GROUP_RECENT, GROUP_ALL, "News"),
            categoryItems(listOf("News", GROUP_ALL), setOf(GROUP_ALL))
        )
    }
}
