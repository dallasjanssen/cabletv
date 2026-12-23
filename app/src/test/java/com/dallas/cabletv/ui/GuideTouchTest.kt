package com.dallas.cabletv.ui

import com.dallas.cabletv.data.GuideSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class GuideTouchTest {
    private val hour = 2 * SLOT
    private val newYork = TimeZone.getTimeZone("America/New_York")
    private val nepal = TimeZone.getTimeZone("Asia/Kathmandu")

    private fun at(zone: TimeZone, day: Int, h: Int, m: Int = 0): Long =
        Calendar.getInstance(zone).apply {
            clear()
            set(2027, Calendar.JANUARY, day, h, m)
        }.timeInMillis

    @Test
    fun timeAndPixelsTurnIntoEachOther() {
        assertEquals(200f, timeToPx(hour, 100f), 0.001f)
        assertEquals(hour, pxToTime(200f, 100f))
        assertEquals(-SLOT / 2, pxToTime(-50f, 100f))
        assertEquals(0L, pxToTime(50f, 0f))
    }

    @Test
    fun aSwipeMovesTimeAndStopsAtTheEnds() {
        val t = at(newYork, 5, 12)
        assertEquals(t + SLOT, scrolledStart(t, 100f, 100f, t - hour, t + hour))
        assertEquals(t + hour, scrolledStart(t, 900f, 100f, t - hour, t + hour))
        assertEquals(t - hour, scrolledStart(t, -900f, 100f, t - hour, t + hour))
    }

    @Test
    fun manySmallMovesAddUpToOneLongOne() {
        val t = at(newYork, 5, 12)
        var s = t
        repeat(1000) { s = scrolledStart(s, 0.5f, 264f, t - 48 * hour, t + 48 * hour) }
        assertEquals(500f, timeToPx(s - t, 264f), 0.1f)
    }

    @Test
    fun theLatestStartLeavesTheLastHalfHourAtTheRight() {
        val t = at(newYork, 5, 12)
        assertEquals(t + 48 * hour - hour, latestStart(t, t + 48 * hour, hour + SLOT))
        // A screen wider than the whole guide does not go past its beginning.
        assertEquals(t, latestStart(t, t + SLOT, 10 * hour))
    }

    @Test
    fun theStretchCoversTheScreenWithRoomOnBothSides() {
        for (zone in listOf(newYork, nepal)) {
            val span = 5 * SLOT / 2
            for (minute in 0..59 step 7) {
                val start = at(zone, 5, 12, minute)
                val s = stretchAround(start, span, zone)
                assertTrue(s.from <= start - SLOT)
                assertTrue(s.to >= start + span + SLOT)
                assertTrue(s.to - s.from <= span + 4 * SLOT)
            }
            // It stays the same until a half hour is crossed.
            assertEquals(stretchAround(at(zone, 5, 12), span, zone), stretchAround(at(zone, 5, 12, 29), span, zone))
        }
    }

    @Test
    fun aLongGlideStartsNearItsEndAndAShortOneWhereItIs() {
        val t = at(newYork, 5, 12)
        assertEquals(t + 24 * hour - 3 * SLOT, glideStart(t, t + 24 * hour, hour))
        assertEquals(t + 3 * SLOT, glideStart(t + 24 * hour, t, hour))
        assertEquals(t + SLOT, glideStart(t + SLOT, t, hour))
    }

    @Test
    fun aTitleStaysOnScreenUntilItsCellIsNearlyGone() {
        assertEquals(0f, titleShift(-30f, 200f, 40f), 0f)
        assertEquals(100f, titleShift(100f, 200f, 40f), 0f)
        assertEquals(160f, titleShift(190f, 200f, 40f), 0f)
        assertEquals(0f, titleShift(10f, 20f, 40f), 0f)
    }

    @Test
    fun aProgrammeOffersOnlyWhatCanBeDone() {
        assertEquals(listOf(TouchChoice.WatchNow), touchChoices(GuideSelection.WatchLive))
        assertEquals(listOf(TouchChoice.WatchNow, TouchChoice.FromStart), touchChoices(GuideSelection.LiveOrStart))
        assertEquals(listOf(TouchChoice.FromStart), touchChoices(GuideSelection.Replay))
        assertEquals(listOf(TouchChoice.Remind, TouchChoice.Record), touchChoices(GuideSelection.Later))
        assertTrue(touchChoices(GuideSelection.Unavailable).isEmpty())
    }

    @Test
    fun theDayIsNamedNearToday() {
        val now = at(newYork, 5, 23, 40)
        assertEquals("Today", dayLabel(at(newYork, 5, 1), now, newYork))
        assertEquals("Tomorrow", dayLabel(at(newYork, 6, 0), now, newYork))
        assertEquals("Yesterday", dayLabel(at(newYork, 4, 23), now, newYork))
        assertEquals("Thu, Jan 7", dayLabel(at(newYork, 7, 8), now, newYork))
    }
}
