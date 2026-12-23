package com.dallas.cabletv.data.companion.client

import com.dallas.cabletv.data.Settings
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

    private fun loginsSent(settings: Settings, seen: JSONObject?, copy: JSONObject? = oldCopy): JSONObject =
        phoneSyncFile(copy, newerPhoneLogins(phoneLogins(settings), seen))!!.getJSONObject("sections").getJSONObject("logins")

    @Test
    fun aNewProviderOnThePhoneReplacesTheOneInTheCopy() {
        val seen = phoneLogins(Settings(xtreamServer = "http://old", xtreamUser = "o", xtreamPass = "p"))
        for (before in listOf(null, JSONObject(), seen)) {
            val sent = loginsSent(newProvider, before)
            assertEquals("http://new", sent.getString("xtream_server"))
            assertEquals("the old portal is cleared", "", sent.getString("stalker_url"))
            assertEquals("Jellyfin is kept from the copy", "http://jf", sent.getString("jellyfin_server"))
        }
        val file = phoneSyncFile(oldCopy, newerPhoneLogins(phoneLogins(newProvider), null))!!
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
        assertNull(phoneSyncFile(null, newerPhoneLogins(phoneLogins(Settings()), null)))
    }
}
