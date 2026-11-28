package com.dallas.cabletv.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChannelCacheTest {
    private val full = LiveChannel(
        id = "101",
        number = 7,
        name = "UK| BBC One",
        logo = "https://logos.example/bbc.png",
        group = "News",
        streamUrl = "https://p.example/live/u/p/101.m3u8",
        epgId = "bbc1.uk",
        catchup = true,
        archiveDays = 3,
        fallbackStreamUrl = "https://p.example/live/u/p/101.ts",
        catchupType = "shift",
        catchupSource = "https://p.example/timeshift/{start}",
        origin = "playlist"
    )

    private val bare = LiveChannel(
        id = "stk:9",
        number = 1,
        name = "Plain",
        logo = null,
        group = "Other",
        streamUrl = "http://portal.example/ch/9",
        epgId = null
    )

    @Test
    fun roundTripKeepsEveryField() {
        val back = liveChannelsFromJson(JSONArray(liveChannelsToJson(listOf(full, bare)).toString()))
        assertEquals(listOf(full, bare), back)
    }

    @Test
    fun entriesWithoutIdOrStreamAreSkipped() {
        val arr = JSONArray()
            .put(JSONObject().put("id", "").put("streamUrl", "http://x"))
            .put(JSONObject().put("id", "2").put("streamUrl", ""))
            .put(JSONObject().put("id", "3").put("streamUrl", "http://ok"))
        val back = liveChannelsFromJson(arr)
        assertEquals(listOf("3"), back.map { it.id })
    }

    @Test
    fun nullOptionalFieldsStayNull() {
        val back = liveChannelsFromJson(liveChannelsToJson(listOf(bare)))
        assertNull(back.single().logo)
        assertNull(back.single().fallbackStreamUrl)
        assertNull(back.single().epgId)
    }

    @Test
    fun keyChangesWithTheLogin() {
        val a = channelCacheKey("http://p.example", "user", "pass", "", "", "")
        val b = channelCacheKey("http://p.example", "user", "other", "", "", "")
        val c = channelCacheKey("http://p.example", "user", "pass", "", "", "")
        assertEquals(a, c)
        assertNotEquals(a, b)
        assertEquals(64, a.length)
    }
}
