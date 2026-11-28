package com.dallas.cabletv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FavoritesShareTest {

    private fun ch(id: String, number: Int, logo: String? = null) =
        LiveChannel(id = id, number = number, name = "Channel $id", logo = logo, group = "", streamUrl = "http://x/live/u/p/$id.ts", epgId = "epg$id")

    @Test
    fun keepsOnlyFavoritesInChannelOrder() {
        val channels = listOf(ch("a", 1), ch("b", 2), ch("c", 3))
        val shared = FavoritesShare.build(channels, setOf("c", "a"))
        assertEquals(listOf("a", "c"), shared.map { it.id })
        assertEquals(listOf(1, 3), shared.map { it.number })
    }

    @Test
    fun dropsLogosThatCarryALogin() {
        assertEquals("http://logos.example/espn.png", FavoritesShare.shareableLogo("http://logos.example/espn.png"))
        assertNull(FavoritesShare.shareableLogo("http://portal.example/live/user/pass/logo.png"))
        assertNull(FavoritesShare.shareableLogo("http://portal.example/logo.png?username=me&password=secret"))
        assertNull(FavoritesShare.shareableLogo("file:///sdcard/logos/espn.png"))
        assertNull(FavoritesShare.shareableLogo(null))
    }

    @Test
    fun neverSharesStreamAddresses() {
        val json = FavoritesShare.toJson(FavoritesShare.build(listOf(ch("a", 1)), setOf("a")))
        assertEquals(false, json.contains("live/u/p"))
    }

    @Test
    fun roundTripsThroughJson() {
        val list = listOf(
            SharedFavorite("a", 4, "ESPN", "https://logos.example/espn.png", "espn.us"),
            SharedFavorite("b", 12, "NBC", null, null),
        )
        assertEquals(list, FavoritesShare.fromJson(FavoritesShare.toJson(list)))
    }

    @Test
    fun readsNothingFromBadText() {
        assertEquals(emptyList<SharedFavorite>(), FavoritesShare.fromJson(null))
        assertEquals(emptyList<SharedFavorite>(), FavoritesShare.fromJson("not json"))
    }
}
