package com.dallas.cabletv.data

import org.json.JSONObject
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
    fun movieFilesKeepTheirOwnType() {
        assertEquals("video/mp4", castTitleType("http://host/movie/u/p/1.mp4"))
        assertEquals("video/x-matroska", castTitleType("http://host/movie/u/p/1.mkv"))
        assertNull(castTitleType("http://host/movie/u/p/1.avi"))
        assertEquals("video/mp4", castTitleType("http://host.tv/movie/u/p/1"))
    }

    @Test
    fun jellyfinTitlesAreAskedForAsHls() {
        val url = jellyfinCastUrl("http://jf:8096", "abc", "src", "tok", "s1", audioIndex = 2, burnSubtitle = null)
        assertEquals(CAST_HLS, castTitleType(url))
        assertEquals(true, url.contains("/Videos/abc/master.m3u8?MediaSourceId=src&"))
        assertEquals(true, url.contains("&AudioStreamIndex=2"))
        assertEquals(false, url.contains("SubtitleStreamIndex"))
    }

    @Test
    fun jellyfinTracksAreRead() {
        val json = JSONObject(
            """{"MediaSources":[{"Id":"src","MediaStreams":[
                {"Type":"Video","Index":0},
                {"Type":"Audio","Index":1,"DisplayTitle":"English AAC","IsDefault":true},
                {"Type":"Subtitle","Index":2,"DisplayTitle":"English","IsTextSubtitleStream":true,"IsForced":true},
                {"Type":"Subtitle","Index":3,"DisplayTitle":"French PGS","IsTextSubtitleStream":false}]}]}"""
        )
        val streams = parseCastStreams(json, "abc")
        assertEquals("src", streams.mediaSourceId)
        assertEquals(listOf(JellyfinTrack(1, "English AAC", isDefault = true)), streams.audio)
        assertEquals(listOf(true, false), streams.subtitles.map { it.isText })
        assertEquals(true, streams.subtitles.first().isForced)
    }

    @Test
    fun anAddressWithNoExtensionIsTriedAsHls() {
        assertEquals(CAST_HLS, castContentType("http://host:8080/user/pass/123"))
        assertEquals("video/mp4", castContentType("http://host/clip.mp4"))
    }
}
