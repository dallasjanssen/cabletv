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
    fun noLockMeansNoBlur() {
        assertFalse(isArtBlurred(vod("Film", "Adult"), listOf("ADULT"), pinSet = false, unlocked = false))
    }

    @Test
    fun enteredPinRemovesBlur() {
        assertFalse(isArtBlurred(vod("Film", "Adult"), listOf("ADULT"), pinSet = true, unlocked = true))
    }

    @Test
    fun adultCategoryIsFlagged() {
        assertTrue(isArtBlurred(vod("Film", "Adult Movies"), emptyList(), pinSet = true, unlocked = false))
        assertTrue(isArtBlurred(vod("Film", "xxx"), emptyList(), pinSet = true, unlocked = false))
        assertFalse(isArtBlurred(vod("Film", "Drama"), emptyList(), pinSet = true, unlocked = false))
    }

    @Test
    fun lockTermMatchesNameCategoryOrShow() {
        val terms = listOf("KIDS")
        assertTrue(isArtBlurred(vod("Kids Show"), terms, pinSet = true, unlocked = false))
        assertTrue(isArtBlurred(vod("Film", "Kids"), terms, pinSet = true, unlocked = false))
        assertTrue(isArtBlurred(vod("Episode 1", "Drama", seriesName = "Kids Show"), terms, pinSet = true, unlocked = false))
        assertFalse(isArtBlurred(vod("Film", "Drama"), terms, pinSet = true, unlocked = false))
    }
}
