package com.dallas.cabletv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LastWatchedShareTest {

    private fun channel(logo: String?) = LiveChannel(
        id = "1225", number = 1225, name = "HALLMARK", logo = logo, group = "Drama",
        streamUrl = "http://provider.example/live/user/pass/1225.ts", epgId = "hallmark.us",
    )

    @Test
    fun sharesIdentityAndEpgIdButNeverTheStreamAddress() {
        val shared = LastWatchedShare.build(channel(logo = null))
        assertEquals("1225", shared.id)
        assertEquals(1225, shared.number)
        assertEquals("HALLMARK", shared.name)
        assertEquals("hallmark.us", shared.epgId)
        assertNull(shared.logo)
    }

    @Test
    fun aLogoWithALoginIsNotShared() {
        val withLogin = "http://provider.example/logo.png?username=u&password=p"
        assertNull(LastWatchedShare.build(channel(logo = withLogin)).logo)
    }

    @Test
    fun aSharedChannelSurvivesTheJsonRoundTrip() {
        val shared = LastWatchedShare.build(channel(logo = "https://cdn.example/hallmark.png"))
        val back = FavoritesShare.fromJson(FavoritesShare.toJson(listOf(shared))).single()
        assertEquals(shared, back)
    }
}
