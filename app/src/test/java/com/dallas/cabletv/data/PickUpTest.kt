package com.dallas.cabletv.data

import org.junit.Assert.assertEquals
import org.junit.Test

class PickUpTest {

    private fun episode(source: String, id: String, series: String?, season: Int = 1, ep: Int = 1) = VodItem(
        id = id, name = "Ep $id", year = null, overview = null, posterUrl = "", streamUrl = "",
        type = "Episode", source = source, season = season, episode = ep, seriesName = "Show $series", seriesId = series
    )

    private fun movie(source: String, id: String) = VodItem(
        id = id, name = "Movie $id", year = 2020, overview = null, posterUrl = "", streamUrl = "",
        type = "Movie", source = source
    )

    @Test
    fun providerNextIsTheEpisodeAfterAFinishedOne() {
        val list = listOf(episode("xtream", "e1", "s1", ep = 1), episode("xtream", "e2", "s1", ep = 2), episode("xtream", "e3", "s1", ep = 3))
        val progress = listOf(SeriesProgress("xtream", "s1", "e1", done = true, at = 500L))
        val next = nextEpisodesFor(progress, { list })
        assertEquals(listOf("e2"), next.map { it.item.id })
        assertEquals(500L, next.first().at)
    }

    @Test
    fun unfinishedOrLastEpisodesGiveNoProviderNext() {
        val list = listOf(episode("xtream", "e1", "s1", ep = 1), episode("xtream", "e2", "s1", ep = 2))
        assertEquals(0, nextEpisodesFor(listOf(SeriesProgress("xtream", "s1", "e1", done = false, at = 1L)), { list }).size)
        assertEquals(0, nextEpisodesFor(listOf(SeriesProgress("xtream", "s1", "e2", done = true, at = 1L)), { list }).size)
    }

    @Test
    fun jellyfinProgressIsNotUsedForProviderNext() {
        val progress = listOf(SeriesProgress("jellyfin", "s1", "e1", done = true, at = 1L))
        assertEquals(0, nextEpisodesFor(progress, { listOf(episode("jellyfin", "e1", "s1"), episode("jellyfin", "e2", "s1")) }).size)
    }

    @Test
    fun unknownEpisodeIdIsSkipped() {
        val progress = listOf(SeriesProgress("xtream", "s1", "gone", done = true, at = 1L))
        assertEquals(0, nextEpisodesFor(progress, { listOf(episode("xtream", "e1", "s1"), episode("xtream", "e2", "s1")) }).size)
    }

    @Test
    fun mergedListIsMostRecentFirst() {
        val resume = listOf(PickUpEntry(movie("xtream", "m1"), at = 100L), PickUpEntry(episode("xtream", "r1", "showA"), at = 300L))
        val next = listOf(PickUpEntry(episode("xtream", "n1", "showB"), at = 200L))
        assertEquals(listOf("r1", "n1", "m1"), mergePickUp(resume, next).map { it.id })
    }

    @Test
    fun nextUpIsDroppedWhileTheSameShowIsPartWayThrough() {
        val resume = listOf(PickUpEntry(episode("xtream", "r1", "showA", ep = 4), at = 300L))
        val next = listOf(
            PickUpEntry(episode("xtream", "n1", "showA", ep = 5), at = 300L),
            PickUpEntry(episode("xtream", "n2", "showB"), at = 100L)
        )
        assertEquals(listOf("r1", "n2"), mergePickUp(resume, next).map { it.id })
    }

    @Test
    fun aTitleListedTwiceAppearsOnce() {
        val resume = listOf(PickUpEntry(movie("jellyfin", "x"), at = 10L))
        val next = listOf(PickUpEntry(movie("jellyfin", "x"), at = 99L))
        assertEquals(listOf("x"), mergePickUp(resume, next).map { it.id })
    }

    @Test
    fun sameIdFromDifferentSourcesDoesNotCollide() {
        val resume = listOf(PickUpEntry(movie("xtream", "7"), at = 1L))
        val next = listOf(PickUpEntry(movie("jellyfin", "7"), at = 2L))
        assertEquals(2, mergePickUp(resume, next).size)
    }

    @Test
    fun mergeRespectsTheLimit() {
        val resume = (1..20).map { PickUpEntry(movie("jellyfin", "$it"), at = it.toLong()) }
        assertEquals(12, mergePickUp(resume, emptyList()).size)
    }

    @Test
    fun homeNextUpOrdersByLastWatchedTime() {
        val jellyfin = listOf(episode("jellyfin", "j1", "showJ"), episode("jellyfin", "j2", "showK"))
        val progress = listOf(SeriesProgress("jellyfin", "showK", "x", done = true, at = 900L))
        val provider = listOf(PickUpEntry(episode("xtream", "p1", "showP"), at = 500L))
        assertEquals(listOf("j2", "p1", "j1"), orderNextUp(jellyfin, provider, progress).map { it.id })
    }
}
