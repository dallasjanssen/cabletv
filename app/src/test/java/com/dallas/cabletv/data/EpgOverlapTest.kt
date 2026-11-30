package com.dallas.cabletv.data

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
    fun nowAndNextAgreeWithTheGridOnAnOverlap() {
        val list = withoutOverlaps(listOf(Program("Miles", 0L, 2 * hour), Program("Secret", 2 * min, 2 * hour)))
        // At 1 hour in, the show on is the later-starting one, which is the cell the grid draws there.
        val onAir = list.first { hour >= it.start && hour < it.end }
        assertEquals("Secret", onAir.title)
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
