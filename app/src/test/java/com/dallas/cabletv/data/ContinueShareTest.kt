package com.dallas.cabletv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ContinueShareTest {

    private fun item(
        id: String, name: String, type: String, progress: Float?, runtime: Int?,
        season: Int? = null, episode: Int? = null, series: String? = null, year: Int? = null, backdrop: String? = null,
    ) = VodItem(
        id = id, name = name, year = year, overview = null,
        posterUrl = "http://jf/Items/$id/Images/Primary?api_key=secret",
        streamUrl = "http://jf/Videos/$id/stream?api_key=secret",
        type = type, season = season, episode = episode, seriesName = series,
        runtimeMinutes = runtime, progress = progress, backdropUrl = backdrop,
    )

    @Test
    fun episodesShowTheirShowAndEpisode() {
        val row = ContinueShare.rows(listOf(item("e1", "Pilot", "Episode", 0.25f, 40, 1, 1, "Severance", backdrop = "http://jf/b"))).single()
        assertEquals("Severance", row.title)
        assertEquals("S1  ·  E1  ·  Pilot", row.subtitle)
        assertEquals(30, row.minutesLeft)
        assertEquals("backdrop", row.imageKind)
    }

    @Test
    fun moviesShowTheirYearAndFallBackToThePoster() {
        val row = ContinueShare.rows(listOf(item("m1", "Heat", "Movie", 0.5f, 170, year = 1995))).single()
        assertEquals("Heat", row.title)
        assertEquals("1995", row.subtitle)
        assertEquals(85, row.minutesLeft)
        assertEquals("poster", row.imageKind)
    }

    @Test
    fun missingProgressAndRuntimeAreSafe() {
        val row = ContinueShare.rows(listOf(item("m2", "Alien", "Movie", null, null))).single()
        assertEquals(0f, row.progress)
        assertNull(row.minutesLeft)
    }

    @Test
    fun rowsNeverCarryTheLogin() {
        val row = ContinueShare.rows(listOf(item("m3", "Up", "Movie", 0.1f, 90))).single()
        assertEquals(false, row.toString().contains("secret"))
    }

    @Test
    fun snapshotRoundTripsRows() {
        val rows = listOf(
            ContinueRow("e1", "Severance", "S1  ·  E1  ·  Pilot", 0.25f, 30, "backdrop"),
            ContinueRow("m2", "Alien", "", 0f, null, "poster"),
        )
        assertEquals(rows, ContinueShare.fromJson(ContinueShare.toJson(rows)))
    }

    @Test
    fun snapshotDropsBadIdsAndGarbage() {
        val text = """[{"id":"../x","title":"t"},{"id":"ok-1","title":"t","imageKind":"weird"}]"""
        val rows = ContinueShare.fromJson(text)
        assertEquals(listOf("ok-1"), rows.map { it.id })
        assertEquals("poster", rows.single().imageKind)
        assertEquals(emptyList<ContinueRow>(), ContinueShare.fromJson("nope"))
    }
}
