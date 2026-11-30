package com.dallas.cabletv.ui

import com.dallas.cabletv.data.VodItem
import org.junit.Assert.assertEquals
import org.junit.Test

class ResumeSubtitleTest {
    private fun episode(name: String, season: Int?, episode: Int?, series: String?, progress: Float? = null, runtime: Int? = null) = VodItem(
        id = "e1", name = name, year = null, overview = null, posterUrl = "", streamUrl = "",
        type = "Episode", season = season, episode = episode, seriesName = series,
        progress = progress, runtimeMinutes = runtime
    )

    @Test
    fun episodeLabelIsNotRepeatedWithItsOwnName() {
        val item = episode("Episode 1", season = 1, episode = 1, series = "Ann Droid")
        assertEquals("S1 E1", resumeSubtitle(item))
    }

    @Test
    fun episodeWithTimeLeftKeepsBothParts() {
        val item = episode("Episode 1", season = 1, episode = 1, series = "Ann Droid", progress = 0.5f, runtime = 40)
        assertEquals("S1 E1 · 20 min left", resumeSubtitle(item))
    }

    @Test
    fun episodeWithoutNumbersFallsBackToItsName() {
        val item = episode("The Pilot", season = null, episode = null, series = "Ann Droid")
        assertEquals("The Pilot", resumeSubtitle(item))
    }
}
