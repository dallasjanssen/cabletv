package com.dallas.cabletv.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtBlurTest {

    private fun vod(name: String, category: String = "", seriesName: String? = null) = VodItem(
        id = name, name = name, year = null, overview = null, posterUrl = "", streamUrl = "",
        type = "Movie", category = category, seriesName = seriesName
    )

    @Test
    fun noPinMeansNothingIsFlagged() {
        assertFalse(isFlaggedVod(vod("Film", "Adult"), listOf("ADULT"), pinSet = false))
        assertFalse(isFlaggedVod(vod("Kids Show"), listOf("KIDS"), pinSet = false))
    }

    @Test
    fun adultCategoryIsFlaggedWithPin() {
        assertTrue(isFlaggedVod(vod("Film", "Adult Movies"), emptyList(), pinSet = true))
        assertTrue(isFlaggedVod(vod("Film", "xxx"), emptyList(), pinSet = true))
        assertFalse(isFlaggedVod(vod("Film", "Drama"), emptyList(), pinSet = true))
    }

    @Test
    fun lockTermMatchesNameCategoryOrShow() {
        val terms = listOf("KIDS")
        assertTrue(isFlaggedVod(vod("Kids Show"), terms, pinSet = true))
        assertTrue(isFlaggedVod(vod("Film", "Kids"), terms, pinSet = true))
        assertTrue(isFlaggedVod(vod("Episode 1", "Drama", seriesName = "Kids Show"), terms, pinSet = true))
        assertFalse(isFlaggedVod(vod("Film", "Drama"), terms, pinSet = true))
    }
}
