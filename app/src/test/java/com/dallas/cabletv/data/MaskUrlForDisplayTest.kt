package com.dallas.cabletv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MaskUrlForDisplayTest {
    @Test
    fun xtreamServerShowsSchemeAndHostPort() {
        assertEquals("http://panel.example.com:8080", maskUrlForDisplay("http://panel.example.com:8080"))
        assertEquals("http://panel.example.com:8080", maskUrlForDisplay("http://panel.example.com:8080/"))
    }

    @Test
    fun playlistWithQueryLoginIsMasked() {
        val shown = maskUrlForDisplay("http://host.tv:8000/get.php?username=bob&password=hunter2&type=m3u_plus")
        assertEquals("http://host.tv:8000", shown)
        assertFalse(shown.contains("bob"))
        assertFalse(shown.contains("hunter2"))
    }

    @Test
    fun passwordFirstAndTokenQueriesAreMasked() {
        assertEquals("https://epg.example.com", maskUrlForDisplay("https://epg.example.com/xmltv.php?password=pw&username=u"))
        assertEquals("https://cdn.example.com", maskUrlForDisplay("https://cdn.example.com/list.m3u?token=abc123&api_key=zzz"))
    }

    @Test
    fun pathLoginIsMasked() {
        val shown = maskUrlForDisplay("http://h.example:80/live/bob/secret/12.ts")
        assertEquals("http://h.example:80", shown)
        assertFalse(shown.contains("secret"))
    }

    @Test
    fun userInfoIsDropped() {
        assertEquals("http://example.com", maskUrlForDisplay("http://bob:secret@example.com/path"))
    }

    @Test
    fun stalkerPortalShowsHostOnly() {
        assertEquals("http://portal.example.com", maskUrlForDisplay("http://portal.example.com/stalker_portal/c/"))
    }

    @Test
    fun listOfGuideLinksIsMaskedOneByOne() {
        assertEquals(
            "http://a.example, https://b.example:8443",
            maskUrlForDisplay("http://a.example/x?username=u&password=p, https://b.example:8443/y?token=t")
        )
    }

    @Test
    fun schemeLessAddressAndEmpty() {
        assertEquals("192.168.1.20:8096", maskUrlForDisplay("192.168.1.20:8096/web"))
        assertEquals("", maskUrlForDisplay("  "))
    }

    @Test
    fun displayNeverContainsAnyCredentialValue() {
        val inputs = listOf(
            "http://h/get.php?username=USERX&password=PASSX",
            "http://h/live/USERX/PASSX/1.ts",
            "http://USERX:PASSX@h/",
            "http://h/api?mac=00:1A:79:00:00:00&token=TOKX"
        )
        for (i in inputs) {
            val shown = maskUrlForDisplay(i)
            for (s in listOf("USERX", "PASSX", "TOKX", "00:1A")) assertFalse("$i -> $shown", shown.contains(s))
        }
    }
}
