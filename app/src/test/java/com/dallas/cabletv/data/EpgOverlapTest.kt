package com.dallas.cabletv.data

import com.dallas.cabletv.ui.guideCells
import org.junit.Assert.assertEquals
import org.junit.Test

class EpgOverlapTest {
    private val min = 60_000L
    private val hour = 60 * min

    @Test
    fun anEarlierShowIsTrimmedWhereTheLaterOneStarts() {
        // Two feeds disagree on the start: one has the show at 0:00, the other at 0:02.
        val out = withoutOverlaps(listOf(Program("Miles", 0L, 2 * hour), Program("Secret", 2 * min, 2 * hour)))
        assertEquals(2, out.size)
        assertEquals(0L, out[0].start)
        assertEquals(2 * min, out[0].end)
        assertEquals(2 * min, out[1].start)
        assertEquals(2 * hour, out[1].end)
    }

    @Test
    fun onAirPicksTheShowTheGridDrawsAndKeepsItsListedTimes() {
        val miles = Program("Miles", 0L, 2 * hour)
        val secret = Program("Secret", 2 * min, 2 * hour)
        // At 1 hour in, the grid draws Secret under now. Record and Replay must still get the full listing.
        assertEquals(secret, onAir(listOf(miles, secret), hour))
        assertEquals(2 * hour, onAir(listOf(miles, secret), hour)!!.end)
    }

    @Test
    fun aNestedShowFallsBackToTheLongerShowWhileItAirs() {
        val film = Program("Film", 0L, 5 * hour)
        val early = Program("Early", hour, 2 * hour)
        // After the nested show has ended, the film is still on and is what now and next must name.
        assertEquals(film, onAir(listOf(film, early), 3 * hour))
        assertEquals(early, onAir(listOf(film, early), hour + 30 * min))
    }

    @Test
    fun gridCellsKeepTheListedProgrammeForRecordAndReplay() {
        val film = Program("Film", 0L, 5 * hour)
        val early = Program("Early", hour, 2 * hour)
        val cells = guideCells(listOf(film, early))
        assertEquals(5 * hour, cells[0].program.end)
        assertEquals(2 * hour, cells[1].program.end)
    }

    @Test
    fun sameStartKeepsTheFirstListed() {
        val out = withoutOverlaps(listOf(Program("First", 0L, hour), Program("Second", 0L, hour)))
        assertEquals(listOf("First"), out.map { it.title })
    }

    @Test
    fun listingsThatDoNotOverlapAreUnchanged() {
        val input = listOf(Program("A", 0L, hour), Program("B", hour, 2 * hour))
        assertEquals(input, withoutOverlaps(input))
    }

    @Test
    fun emptyOrBackwardsProgrammesAreDropped() {
        val out = withoutOverlaps(listOf(Program("Bad", hour, hour), Program("Ok", 0L, hour)))
        assertEquals(listOf("Ok"), out.map { it.title })
    }
}
