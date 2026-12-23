package com.dallas.cabletv.ui.companion

import com.dallas.cabletv.data.companion.client.BrowseProgram
import com.dallas.cabletv.data.companion.client.GridChannel
import com.dallas.cabletv.data.companion.client.GridPage
import com.dallas.cabletv.data.companion.client.LibraryPage
import com.dallas.cabletv.data.companion.client.TitleItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideWindowTest {
    private val hour = 3_600_000L

    private fun show(title: String, from: Long, to: Long) = BrowseProgram(title, from * hour, to * hour, "", false)
    private fun row(id: String, vararg shows: BrowseProgram) = GridChannel(id, 0, id, false, shows.toList())
    private fun page(from: Long, to: Long, total: Int, vararg rows: GridChannel) =
        GridPage(listOf("All"), "All", from * hour, to * hour, total, rows.toList())

    @Test
    fun laterHoursJoinEachChannelOnce() {
        val first = page(0, 4, 2, row("a", show("One", 0, 3), show("Two", 3, 5)), row("b"))
        val later = page(4, 8, 2, row("a", show("Two", 3, 5), show("Three", 5, 8)), row("c", show("Other", 4, 8)))
        val both = first.withLater(later)
        assertEquals(8 * hour, both.endMs)
        assertEquals(listOf("One", "Two", "Three"), both.channels[0].programs.map { it.title })
        assertEquals(listOf("a", "b"), both.channels.map { it.id })
    }

    @Test
    fun aPageWithNothingNewEndsTheList() {
        val first = page(0, 4, 5, row("a"), row("b"))
        val more = first.withMoreChannels(page(0, 4, 5, row("b"), row("c")))
        assertEquals(listOf("a", "b", "c"), more.channels.map { it.id })
        assertEquals(5, more.total)
        assertEquals(3, more.withMoreChannels(page(0, 4, 5)).total)
    }

    @Test
    fun libraryPagesJoinWithoutRepeats() {
        fun title(id: String) = TitleItem(id, "xtream", "Movie", id, null, false)
        val joined = LibraryPage(listOf(title("1"), title("2")), 9).withMore(LibraryPage(listOf(title("2"), title("3")), 9))
        assertEquals(listOf("1", "2", "3"), joined.items.map { it.id })
        assertEquals(3, joined.withMore(LibraryPage(emptyList(), 9)).total)
    }

    @Test
    fun theGuideStopsGrowingAfterADay() {
        assertTrue(canShowLater(page(0, 20, 1, row("a"))))
        assertFalse(canShowLater(page(0, 24, 1, row("a"))))
        assertFalse(canShowLater(page(0, 4, 0)))
    }

    @Test
    fun onlyTheHoursAroundTheScreenAreDrawn() {
        // 100 px to a half hour, so 200 to an hour. The screen shows hours 3 to 5.
        assertEquals(2 * hour..7 * hour, drawnSpan(600, 400, 100f))
        assertEquals(0L..4 * hour, drawnSpan(0, 400, 100f))
    }

    @Test
    fun theNextPageIsAskedForBeforeTheEnd() {
        assertFalse(nearEnd(20, 60))
        assertTrue(nearEnd(50, 60))
        assertFalse(nearEnd(0, 0))
    }

    @Test
    fun searchWaitsForTwoLetters() {
        assertFalse(searchable(" a "))
        assertTrue(searchable("ab"))
    }
}
