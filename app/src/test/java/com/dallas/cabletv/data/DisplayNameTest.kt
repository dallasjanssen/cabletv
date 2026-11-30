package com.dallas.cabletv.data

import org.junit.Assert.assertEquals
import org.junit.Test

class DisplayNameTest {

    @Test
    fun removesProviderTagsFromCategoryAndChannelNames() {
        assertEquals("ENTERTAINMENT", cleanDisplayName("US| ENTERTAINMENT HD/RAW 60fps"))
        assertEquals("APPLE+ MOVIES", cleanDisplayName("APPLE+ MOVIES 4K 3840P Dolby VISION"))
    }

    @Test
    fun removesCountryAndServicePrefixesFromTitles() {
        assertEquals("Way of the Warrior Kid", cleanDisplayName("EN - Way of the Warrior Kid"))
        assertEquals("Mamma Mia!", cleanDisplayName("4K-A+ - Mamma Mia!"))
        assertEquals("Patton Oswalt", cleanDisplayName("NF - Patton Oswalt"))
    }

    @Test
    fun keepsTitlesThatHaveNoPrefixOrTags() {
        assertEquals("Dune - Part Two", cleanDisplayName("Dune - Part Two"))
        assertEquals("Spider-Man", cleanDisplayName("Spider-Man"))
        assertEquals("Up", cleanDisplayName("Up"))
        assertEquals("Raw", cleanDisplayName("Raw"))
    }

    @Test
    fun returnsTheInputWhenNothingWouldBeLeft() {
        assertEquals("HD", cleanDisplayName("HD"))
        assertEquals("", cleanDisplayName("   "))
    }

    @Test
    fun isIdempotent() {
        val once = cleanDisplayName("US| ENTERTAINMENT HD/RAW 60fps")
        assertEquals(once, cleanDisplayName(once))
        val title = cleanDisplayName("NF - Patton Oswalt")
        assertEquals(title, cleanDisplayName(title))
    }

    @Test
    fun channelNamesStillGetSettingsPrefixesAndSuffixes() {
        assertEquals("BBC One", tidyChannelName("UK| BBC One HD", prefixes = "", suffixes = "| HD"))
        assertEquals("News", tidyChannelName("US: News", prefixes = "US:", suffixes = ""))
    }
}
