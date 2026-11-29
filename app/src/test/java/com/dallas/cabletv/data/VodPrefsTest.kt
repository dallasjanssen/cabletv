package com.dallas.cabletv.data

import org.junit.Assert.assertEquals
import org.junit.Test

class VodPrefsTest {

    @Test
    fun subtitleSizeCyclesAndWraps() {
        assertEquals(SubtitleSize.Medium, SubtitleSize.Small.next())
        assertEquals(SubtitleSize.Large, SubtitleSize.Medium.next())
        assertEquals(SubtitleSize.Small, SubtitleSize.Large.next())
    }

    @Test
    fun subtitleLookCyclesBetweenTheTwoChoices() {
        assertEquals(SubtitleLook.Box, SubtitleLook.Outline.next())
        assertEquals(SubtitleLook.Outline, SubtitleLook.Box.next())
    }

    @Test
    fun unknownSavedNamesFallBackToDefaults() {
        assertEquals(SubtitleSize.Medium, SubtitleSize.fromName(null))
        assertEquals(SubtitleSize.Medium, SubtitleSize.fromName("Huge"))
        assertEquals(SubtitleLook.Outline, SubtitleLook.fromName("nonsense"))
        assertEquals(SubtitleSize.Large, SubtitleSize.fromName("Large"))
        assertEquals(SubtitleLook.Box, SubtitleLook.fromName("Box"))
    }
}
