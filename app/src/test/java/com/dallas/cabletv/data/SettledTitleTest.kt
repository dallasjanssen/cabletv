package com.dallas.cabletv.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettledTitleTest {
    private fun movie(positionMs: Long, played: Boolean) = VodItem(
        id = "1", name = "Movie", year = null, overview = null, posterUrl = "", streamUrl = "",
        type = "Movie", played = played, positionMs = positionMs
    )

    private val finished = SettledTitle(serverPositionMs = 433_000L, serverPlayed = false, watched = true)

    @Test
    fun coversACopyLoadedBeforeTheTitleWasFinished() {
        assertTrue(finished.appliesTo(movie(433_000L, played = false)))
    }

    @Test
    fun givesWayOnceTheServerSaysSomethingElse() {
        assertFalse(finished.appliesTo(movie(0L, played = true)))
        assertFalse(finished.appliesTo(movie(1_200_000L, played = false)))
    }
}
