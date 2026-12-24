package com.dallas.cabletv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CastFormatsTest {
    @Test
    fun hlsIsCastAsHls() {
        assertEquals(CAST_HLS, castContentType("http://host/live/u/p/1.m3u8"))
        assertEquals(CAST_HLS, castContentType("https://host/a/INDEX.M3U8?token=x.ts"))
    }

    @Test
    fun rawTransportStreamsCannotBeCast() {
        assertNull(castContentType("http://host/live/u/p/1.ts"))
        assertNull(castContentType("http://host/live/u/p/1.TS?token=abc"))
    }

    @Test
    fun onlyWebAddressesCanBeCast() {
        assertNull(castContentType("udp://239.0.0.1:1234"))
        assertNull(castContentType("rtsp://host/stream"))
    }

    @Test
    fun anAddressWithNoExtensionIsTriedAsHls() {
        assertEquals(CAST_HLS, castContentType("http://host:8080/user/pass/123"))
        assertEquals("video/mp4", castContentType("http://host/clip.mp4"))
    }
}
