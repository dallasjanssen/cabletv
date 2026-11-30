package com.dallas.cabletv.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SafeDisplayTest {
    @Test
    fun playlistLinkShowsOnlyTheHost() {
        assertEquals("example.com:8080", displayHost("http://example.com:8080/get.php?username=bob&password=secret&type=m3u"))
    }

    @Test
    fun guideUrlShowsOnlyTheHost() {
        assertEquals("guide.example.com", displayHost("https://guide.example.com/xmltv.php?username=bob&password=secret"))
    }

    @Test
    fun userInfoInAddressIsDropped() {
        assertEquals("example.com", displayHost("http://bob:secret@example.com/path"))
    }

    @Test
    fun schemeLessAddressKeepsHost() {
        assertEquals("192.168.1.20:8096", displayHost("192.168.1.20:8096/web"))
    }

    @Test
    fun emptyAddressShowsNothing() {
        assertEquals("", displayHost("   "))
    }

    @Test
    fun loginNameIsMaskedAndEmptyStaysEmpty() {
        assertEquals("••••••", maskedLogin("bob"))
        assertEquals("", maskedLogin(""))
    }
}
