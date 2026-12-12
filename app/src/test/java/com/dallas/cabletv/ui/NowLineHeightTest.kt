package com.dallas.cabletv.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class NowLineHeightTest {
    @Test
    fun shortListKeepsOneRowPerChannel() {
        assertEquals(400f, nowLineMaxDp(rows = 10, density = 2.5f), 0.01f)
    }

    @Test
    fun longListStaysInsideWhatComposeCanLayOut() {
        val dp = nowLineMaxDp(rows = 20_000, density = 3f)
        assertEquals(262_142f, dp * 3f, 0.01f)
    }

    @Test
    fun emptyListHasNoLine() {
        assertEquals(0f, nowLineMaxDp(rows = 0, density = 2.75f), 0.01f)
    }
}

class GuideSizeTest {
    @Test
    fun rowsAreTallerForTwoLinesAndLargerText() {
        assertEquals(40f, guideRowDp(twoLines = false, fontScale = 1f), 0.01f)
        assertEquals(42f, guideRowDp(twoLines = true, fontScale = 1f), 0.01f)
        assertEquals(46f, guideRowDp(twoLines = false, fontScale = 1.15f), 0.01f)
        // Smaller text does not shrink the rows.
        assertEquals(40f, guideRowDp(twoLines = false, fontScale = 0.85f), 0.01f)
    }

    @Test
    fun detailsOnATvAlwaysHoldThePreview() {
        assertEquals(114f, guideHeadDp(narrow = false, twoTitles = false, fontScale = 1f), 0.01f)
        assertEquals(120f, guideHeadDp(narrow = false, twoTitles = true, fontScale = 1f), 0.01f)
        assertEquals(90f, guideHeadDp(narrow = true, twoTitles = false, fontScale = 1f), 0.01f)
    }
}
