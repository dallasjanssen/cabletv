package com.dallas.cabletv.data.companion.client

import com.dallas.cabletv.data.LineupChannel
import com.dallas.cabletv.data.LineupDoc
import com.dallas.cabletv.data.Profile
import com.dallas.cabletv.data.Settings
import com.dallas.cabletv.data.companion.server.SyncSource
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneSyncTest {

    private fun file(vararg sections: Pair<String, JSONObject>): JSONObject {
        val s = JSONObject()
        sections.forEach { (k, v) -> s.put(k, v) }
        return JSONObject().put("format", 1).put("source_tv", "Living Room").put("sections", s)
    }

    @Test
    fun sectionKeysListWhatTheFileHolds() {
        val data = file("logins" to JSONObject(), "lock" to JSONObject())
        assertEquals(setOf("logins", "lock"), syncSectionKeys(data).toSet())
        assertTrue(syncSectionKeys(JSONObject()).isEmpty())
    }

    @Test
    fun fileWithSectionsKeepsOnlyChosenSectionsItHolds() {
        val data = file("logins" to JSONObject().put("xtream_user", "a"), "lock" to JSONObject().put("pin_record", "x"))
        val out = syncFileWithSections(data, listOf("lock", "favorites"))
        assertEquals(listOf("lock"), syncSectionKeys(out))
        assertEquals("x", out.getJSONObject("sections").getJSONObject("lock").getString("pin_record"))
        assertEquals("Living Room", out.getString("source_tv"))
    }

    @Test
    fun mergeReplacesExportedSectionsAndKeepsTheRest() {
        val old = file(
            "logins" to JSONObject().put("xtream_user", "old"),
            "lock" to JSONObject().put("pin_record", "keep")
        )
        val fresh = file(
            "logins" to JSONObject().put("xtream_user", "new"),
            "channels" to JSONObject().put("hidden_filters", "UK")
        )
        val merged = mergedPhoneCopy(old, fresh).getJSONObject("sections")
        assertEquals("new", merged.getJSONObject("logins").getString("xtream_user"))
        assertEquals("UK", merged.getJSONObject("channels").getString("hidden_filters"))
        assertEquals("keep", merged.getJSONObject("lock").getString("pin_record"))
        assertEquals(setOf("logins", "channels", "lock"), merged.keys().asSequence().toSet())
    }

    @Test
    fun mergeWithNoOlderCopyIsTheExport() {
        val fresh = file("favorites" to JSONObject())
        val merged = mergedPhoneCopy(null, fresh)
        assertEquals(listOf("favorites"), syncSectionKeys(merged))
        assertFalse(merged.getJSONObject("sections").has("logins"))
    }

    private val newProvider = Settings(xtreamServer = "http://new", xtreamUser = "n", xtreamPass = "p")
    private val oldCopy = file(
        "logins" to JSONObject().put("xtream_server", "http://old").put("stalker_url", "http://portal").put("jellyfin_server", "http://jf"),
        "favorites" to JSONObject()
    )

    private fun newer(settings: Settings, seen: JSONObject?): JSONObject = newerPhoneSections(
        JSONObject().put("logins", phoneLogins(settings)),
        seen?.let { JSONObject().put("logins", it) }
    )

    private fun loginsSent(settings: Settings, seen: JSONObject?, copy: JSONObject? = oldCopy): JSONObject =
        phoneSyncFile(copy, newer(settings, seen))!!.getJSONObject("sections").getJSONObject("logins")

    @Test
    fun aNewProviderOnThePhoneReplacesTheOneInTheCopy() {
        val seen = phoneLogins(Settings(xtreamServer = "http://old", xtreamUser = "o", xtreamPass = "p"))
        for (before in listOf(null, JSONObject(), seen)) {
            val sent = loginsSent(newProvider, before)
            assertEquals("http://new", sent.getString("xtream_server"))
            assertEquals("the old portal is cleared", "", sent.getString("stalker_url"))
            assertEquals("Jellyfin is kept from the copy", "http://jf", sent.getString("jellyfin_server"))
        }
        val file = phoneSyncFile(oldCopy, newer(newProvider, null))!!
        assertEquals(setOf("logins", "favorites"), syncSectionKeys(file).toSet())
    }

    @Test
    fun aCopyTakenAfterThePhonesLoginWasSetIsSentAsItIs() {
        val seen = phoneLogins(newProvider)
        assertEquals("http://old", loginsSent(newProvider, seen).getString("xtream_server"))
        // The expiry date the app looks up is not a login change.
        assertEquals("http://old", loginsSent(newProvider.copy(subscriptionExpiryMs = 5L), seen).getString("xtream_server"))
    }

    @Test
    fun aPhoneWithoutACopySendsOnlyTheLoginsItHas() {
        val sent = loginsSent(newProvider, null, copy = null)
        assertEquals("n", sent.getString("xtream_user"))
        assertFalse(sent.has("jellyfin_server"))
    }

    @Test
    fun aPhoneWithNoLoginsNeverSendsBlankOnes() {
        assertEquals("http://old", loginsSent(Settings(), null).getString("xtream_server"))
        assertNull(phoneSyncFile(null, newer(Settings(), null)))
    }

    private class Phone(
        var favs: Map<String, Set<String>> = emptyMap(),
        var settings: Settings = Settings(),
        var doc: LineupDoc = LineupDoc(),
        var pin: String = ""
    ) : SyncSource {
        override fun settings() = settings
        override fun profiles() = listOf(Profile("default", "Main"), Profile("k", "Kids"))
        override fun hiddenFilters(profileId: String): String? = null
        override fun favorites(profileId: String) = favs[profileId].orEmpty()
        override fun pinRecord() = pin
        override fun lineup() = doc
    }

    private fun favorites(file: JSONObject): Map<String, Set<String>> {
        val list = file.getJSONObject("sections").getJSONObject("favorites").getJSONArray("profiles")
        return (0 until list.length()).associate { i ->
            val p = list.getJSONObject(i)
            val ids = p.getJSONArray("favorites")
            p.getString("name") to (0 until ids.length()).map { ids.getString(it) }.toSet()
        }
    }

    private val tvFavorites = file(
        "favorites" to JSONObject(
            """{"profiles": [{"name": "main", "favorites": ["old"]}, {"name": "Kids", "favorites": ["k1"]}, {"name": "Guest", "favorites": ["g1"]}]}"""
        )
    )

    @Test
    fun favoritesPickedOnThePhoneReplaceTheCopysForThatProfileOnly() {
        val phone = Phone(favs = mapOf("default" to setOf("5", "6")))
        val sent = phoneSyncFile(tvFavorites, newerPhoneSections(phoneSections(phone), null))!!
        assertEquals(mapOf("Main" to setOf("5", "6"), "Kids" to setOf("k1"), "Guest" to setOf("g1")), favorites(sent))
    }

    @Test
    fun favoritesPickedOnThePhoneAreSentWithoutACopy() {
        val phone = Phone(favs = mapOf("default" to setOf("5")))
        val sent = phoneSyncFile(null, newerPhoneSections(phoneSections(phone), null))!!
        assertEquals("only what the phone has is sent", listOf("favorites"), syncSectionKeys(sent))
        assertEquals(mapOf("Main" to setOf("5")), favorites(sent))
    }

    @Test
    fun aLaterCopyWinsUntilThePhoneChangesAgain() {
        val phone = Phone(favs = mapOf("default" to setOf("5")))
        val seen = rememberedSections(null, phoneSections(phone), listOf("favorites"))
        assertEquals(0, newerPhoneSections(phoneSections(phone), seen).length())
        phone.favs = mapOf("default" to setOf("5", "7"))
        assertEquals(setOf("5", "7"), favorites(phoneSyncFile(tvFavorites, newerPhoneSections(phoneSections(phone), seen))!!)["Main"])
        phone.favs = emptyMap()
        val cleared = phoneSyncFile(tvFavorites, newerPhoneSections(phoneSections(phone), seen))!!
        assertEquals("cleared after the copy, so cleared on the TV", emptySet<String>(), favorites(cleared)["Main"])
    }

    @Test
    fun anUnusedPhoneSendsNothingOfItsOwn() {
        assertEquals(0, newerPhoneSections(phoneSections(Phone()), null).length())
    }

    @Test
    fun hiddenChannelsLockAndLineupFollowTheSameRule() {
        val phone = Phone(
            settings = Settings(hiddenFilters = "UK", lockedFilters = "ADULT"),
            doc = LineupDoc(lineup = listOf(LineupChannel(206, null, "ESPN", "Sports", ""))),
            pin = "aa:bb"
        )
        val own = phoneSections(phone)
        val newer = newerPhoneSections(own, null)
        assertEquals(setOf("channels", "lock", "lineup"), newer.keys().asSequence().toSet())
        assertEquals("UK", newer.getJSONObject("channels").getString("hidden_filters"))
        assertFalse(newer.getJSONObject("channels").has("strip_prefixes"))
        val seen = JSONObject(rememberedSections(null, own, listOf("channels", "lock", "lineup")).toString())
        assertEquals(0, newerPhoneSections(phoneSections(phone), seen).length())
    }

    @Test
    fun pickingTheOtherEndsPlaceSwapsThem() {
        val places = listOf("tv1", "tv2", PHONE_SYNC_ID)
        assertEquals("tv1", otherSyncEnd(PHONE_SYNC_ID, previous = "tv1", other = PHONE_SYNC_ID, places = places))
        assertEquals("the other end stays when it differs", "tv2", otherSyncEnd("tv1", previous = PHONE_SYNC_ID, other = "tv2", places = places))
    }

    @Test
    fun aPhoneWithNothingToSendIsPassedOverWhenAnotherTvCanSend() {
        val notPhone = { id: String -> id != PHONE_SYNC_ID }
        assertEquals("tv2", otherSyncEnd("tv1", PHONE_SYNC_ID, "tv1", listOf("tv1", "tv2", PHONE_SYNC_ID), notPhone))
        assertEquals("with one TV the ends still differ", PHONE_SYNC_ID, otherSyncEnd("tv1", PHONE_SYNC_ID, "tv1", listOf("tv1", PHONE_SYNC_ID), notPhone))
    }
}
