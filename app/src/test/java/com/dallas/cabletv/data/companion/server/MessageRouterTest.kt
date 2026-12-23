package com.dallas.cabletv.data.companion.server

import com.dallas.cabletv.data.companion.CompanionProtocol
import com.dallas.cabletv.data.companion.CompanionProtocol.Errors
import com.dallas.cabletv.data.companion.client.CompanionRequests
import com.dallas.cabletv.data.companion.client.ReplyMatcher
import com.dallas.cabletv.data.companion.client.TitleItem
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A backend that records what the router asked of it. */
private class FakeBackend : CompanionBackend {
    override val tvName = "Living Room TV"
    override val tvId = "tv-1"
    override val appBuild = 42
    val paired = mutableListOf<PairedPhone>()
    var pin: String? = null
    val keys = mutableListOf<Int>()
    val links = mutableListOf<String>()
    val titles = mutableListOf<String>()
    var failWith: CompanionException? = null
    val favoriteChanges = mutableListOf<Pair<String, Boolean>>()

    override fun isPaired(fingerprint: String) = paired.any { it.fingerprint == fingerprint }
    override fun addPaired(phone: PairedPhone) { paired += phone }
    override fun pinSet() = pin != null
    override fun checkPin(pin: String) = this.pin == pin
    override fun stateMessage(): JSONObject = JSONObject().put("type", "state").put("screen", "live").put("state", "idle")
    override fun pressKey(code: Int) { failWith?.let { throw it }; keys += code }
    override fun openLink(link: String) { links += link }
    override fun favorites(): JSONArray = JSONArray().put(JSONObject().put("id", "1").put("name", "ESPN").put("number", 206))
    override fun setFavorite(channelId: String, on: Boolean): JSONArray {
        failWith?.let { throw it }
        favoriteChanges += channelId to on
        return favorites()
    }
    override fun settings(): JSONObject = JSONObject().put("pin_set", pin != null)
    override fun putSettings(settings: JSONObject) = PutResult(listOf("Saved."), settings)
    override fun exportSync(sections: List<String>): JSONObject = JSONObject().put("format", 1).put("sections", JSONObject())
    override fun importSync(data: JSONObject): List<String> = listOf("Done.")
    override fun debugLog() = DebugLogState(enabled = false, log = "")
    override fun changeDebugLog(enabled: Boolean?, clear: Boolean) = DebugLogState(enabled = enabled ?: false, log = "")
    override fun grid(group: String, startMs: Long, offset: Int, limit: Int) =
        GridView(JSONArray(), group, startMs, startMs, 0, JSONArray())
    override fun search(query: String) = SearchView(JSONArray(), JSONArray())
    override fun library(movies: Boolean, offset: Int, limit: Int) = LibraryView(JSONArray(), 0)
    override fun openTitle(source: String, mediaType: String, id: String): Boolean {
        titles += id
        return id == "tt42"
    }
    override fun lineup(): JSONObject = JSONObject().put("lineup_channels", 7).put("key_set", true)
    override fun putLineup(csv: String?, builtin: Boolean): List<String> = listOf("Lineup saved.")
    override fun putLineupKey(key: String?, model: String?): List<String> = listOf("OpenRouter key saved.")
    override fun buildLineup(): List<String> = listOf("Building the lineup.")
}

class MessageRouterTest {
    private var clock = 50_000L
    private val backend = FakeBackend()
    private val pairing = PairingManager(now = { clock }, newCode = { "482913" })
    private val pins = PinGate(hasPin = { backend.pinSet() }, matches = { backend.checkPin(it) }, now = { clock })
    private val router = MessageRouter(backend, pairing, pins, now = { clock })

    private val tvFp = ByteArray(32) { 1 }
    private val phoneFp = ByteArray(32) { 2 }
    private val conn = ConnectionInfo(tvFp, phoneFp)

    private var nextId = 1

    private fun send(type: String, vararg fields: Pair<String, Any?>): JSONObject {
        val msg = JSONObject().put("type", type).put("id", nextId++)
        fields.forEach { (k, v) -> msg.put(k, v) }
        return router.handle(conn, msg)
    }

    private fun pairPhone() {
        backend.paired += PairedPhone(conn.phoneKey, "Pixel 10", clock)
    }

    private fun assertError(code: String, reply: JSONObject) {
        assertEquals("error", reply.getString("type"))
        assertEquals(code, reply.getString("code"))
        assertTrue(reply.getString("message").isNotBlank())
    }

    @Test
    fun repliesCarryTheRequestId() {
        val reply = send("ping")
        assertEquals("pong", reply.getString("type"))
        assertEquals(1, reply.getInt("re"))
        assertEquals(2, send("ping").getInt("re"))
    }

    /** The request number goes in `id` when a message is sent, so the title needs a field of its own. */
    @Test
    fun aTitleKeepsItsIdWhenTheRequestIsNumbered() {
        pairPhone()
        val item = TitleItem(id = "tt42", source = "jellyfin", mediaType = "Movie", name = "A film", year = 2020, locked = false)
        val message = CompanionRequests.openTitle(item)
        ReplyMatcher().prepare(message)
        val reply = router.handle(conn, message)
        assertEquals("ok", reply.getString("type"))
        assertEquals(listOf("tt42"), backend.titles)
    }

    @Test
    fun aMessageWithoutAnIdGetsAReplyWithoutRe() {
        val reply = router.handle(conn, JSONObject().put("type", "ping"))
        assertEquals("pong", reply.getString("type"))
        assertFalse(reply.has("re"))
    }

    @Test
    fun beforePairingOnlyTheFourOpeningMessagesWork() {
        for (type in listOf("get_state", "key", "open", "get_favorites", "set_favorite", "get_settings", "put_settings", "export_sync", "import_sync", "get_lineup", "put_lineup", "put_lineup_key", "build_lineup", "nonsense")) {
            val reply = send(type)
            assertError(Errors.NOT_PAIRED, reply)
        }
        assertEquals("pong", send("ping").getString("type"))
        assertEquals("welcome", send("hello").getString("type"))
    }

    @Test
    fun helloBeforePairingSaysNotPairedAndHidesThePin() {
        backend.pin = "1234"
        val reply = send("hello", "phone_name" to "Pixel 10", "app_build" to 7)
        assertEquals("welcome", reply.getString("type"))
        assertFalse(reply.getBoolean("paired"))
        assertEquals("Living Room TV", reply.getString("tv_name"))
        assertEquals("tv-1", reply.getString("tv_id"))
        assertEquals(42, reply.getInt("app_build"))
        assertEquals(CompanionProtocol.PROTOCOL_VERSION, reply.getInt("protocol"))
        assertFalse(reply.has("pin_set"))
    }

    @Test
    fun helloAfterPairingReportsThePin() {
        pairPhone()
        assertFalse(send("hello").getBoolean("pin_set"))
        backend.pin = "1234"
        val reply = send("hello")
        assertTrue(reply.getBoolean("paired"))
        assertTrue(reply.getBoolean("pin_set"))
    }

    @Test
    fun anUnknownTypeAfterPairingIsBadRequest() {
        pairPhone()
        assertError(Errors.BAD_REQUEST, send("make_coffee"))
        assertError(Errors.BAD_REQUEST, router.handle(conn, JSONObject()))
    }

    @Test
    fun pairingFromStartToFinish() {
        assertEquals("ok", send("pair_start", "phone_name" to "Pixel 10").getString("type"))
        assertEquals("482 913", pairing.offer.value?.displayCode)

        val wrong = send("pair_finish", "proof" to CompanionProtocol.pairingProof("000000", tvFp, phoneFp))
        assertError(Errors.WRONG_CODE, wrong)
        assertEquals(4, wrong.getInt("attempts_left"))

        val proof = CompanionProtocol.pairingProof("482913", tvFp, phoneFp)
        val done = send("pair_finish", "proof" to proof)
        assertEquals("paired", done.getString("type"))
        assertEquals("Living Room TV", done.getString("tv_name"))
        assertEquals("tv-1", done.getString("tv_id"))
        assertEquals(listOf(PairedPhone(conn.phoneKey, "Pixel 10", clock)), backend.paired)
        assertNull(pairing.offer.value)

        // The phone now counts as paired on the same connection.
        assertEquals("state", send("get_state").getString("type"))
    }

    @Test
    fun fiveWrongCodesLockThePairing() {
        send("pair_start", "phone_name" to "Pixel 10")
        val bad = CompanionProtocol.pairingProof("000000", tvFp, phoneFp)
        repeat(4) { assertError(Errors.WRONG_CODE, send("pair_finish", "proof" to bad)) }
        assertError(Errors.LOCKED, send("pair_finish", "proof" to bad))
        assertError(Errors.CODE_EXPIRED, send("pair_finish", "proof" to CompanionProtocol.pairingProof("482913", tvFp, phoneFp)))
        assertTrue(backend.paired.isEmpty())
    }

    @Test
    fun anExpiredOrCancelledCodeAnswersCodeExpired() {
        send("pair_start", "phone_name" to "Pixel 10")
        clock += CompanionProtocol.PAIR_CODE_LIFETIME_MS
        val proof = CompanionProtocol.pairingProof("482913", tvFp, phoneFp)
        assertError(Errors.CODE_EXPIRED, send("pair_finish", "proof" to proof))

        send("pair_start", "phone_name" to "Pixel 10")
        pairing.cancel()
        assertError(Errors.CODE_EXPIRED, send("pair_finish", "proof" to proof))
    }

    @Test
    fun pairStartNeedsAName() {
        assertError(Errors.BAD_REQUEST, send("pair_start"))
        assertError(Errors.BAD_REQUEST, send("pair_start", "phone_name" to "   "))
        assertNull(pairing.offer.value)
    }

    @Test
    fun aLongNameIsShortenedAndControlCharactersAreDropped() {
        send("pair_start", "phone_name" to ("Pixel\n" + "x".repeat(100)))
        val name = pairing.offer.value!!.phoneName
        assertEquals(MessageRouter.MAX_NAME, name.length)
        assertFalse(name.contains('\n'))
    }

    @Test
    fun pairFinishNeedsAProof() {
        send("pair_start", "phone_name" to "Pixel 10")
        assertError(Errors.BAD_REQUEST, send("pair_finish"))
    }

    @Test
    fun removingAPhoneTakesEffectOnTheNextMessage() {
        pairPhone()
        assertEquals("state", send("get_state").getString("type"))
        backend.paired.clear()
        assertError(Errors.NOT_PAIRED, send("get_state"))
    }

    @Test
    fun stateIsAnsweredWithRe() {
        pairPhone()
        val reply = send("get_state")
        assertEquals("live", reply.getString("screen"))
        assertEquals(reply.getInt("re"), nextId - 1)
    }

    @Test
    fun keysArePressedByNameAndUnknownKeysAreRefused() {
        pairPhone()
        assertEquals("ok", send("key", "key" to "DPAD_UP").getString("type"))
        assertEquals("ok", send("key", "key" to "5").getString("type"))
        assertEquals(listOf(19, 12), backend.keys)
        assertError(Errors.BAD_REQUEST, send("key", "key" to "POWER"))
        assertError(Errors.BAD_REQUEST, send("key"))
        assertEquals(2, backend.keys.size)
    }

    @Test
    fun aBackendFailureBecomesItsErrorCode() {
        pairPhone()
        backend.failWith = CompanionException(Errors.BUSY, "The TV is busy.")
        assertError(Errors.BUSY, send("key", "key" to "BACK"))
    }

    @Test
    fun onlyCabletvLinksAreOpened() {
        pairPhone()
        assertEquals("ok", send("open", "link" to "cabletv://channel?id=1234").getString("type"))
        assertEquals("ok", send("open", "link" to "cabletv://live").getString("type"))
        assertError(Errors.BAD_REQUEST, send("open", "link" to "https://example.com"))
        assertError(Errors.BAD_REQUEST, send("open", "link" to "cabletv://nowhere"))
        assertError(Errors.BAD_REQUEST, send("open"))
        assertEquals(listOf("cabletv://channel?id=1234", "cabletv://live"), backend.links)
    }

    @Test
    fun favoritesAreWrapped() {
        pairPhone()
        val reply = send("get_favorites")
        assertEquals("favorites", reply.getString("type"))
        assertEquals("ESPN", reply.getJSONArray("favorites").getJSONObject(0).getString("name"))
    }

    @Test
    fun settingsNeedNoPinWhenThereIsNone() {
        pairPhone()
        val reply = send("get_settings")
        assertEquals("settings", reply.getString("type"))
        assertFalse(reply.getJSONObject("settings").getBoolean("pin_set"))
    }

    @Test
    fun settingsAndSyncAskForThePin() {
        pairPhone()
        backend.pin = "1234"
        val requests = listOf(
            "get_settings" to emptyArray<Pair<String, Any?>>(),
            "put_settings" to arrayOf<Pair<String, Any?>>("settings" to JSONObject()),
            "get_lineup" to emptyArray<Pair<String, Any?>>(),
            "put_lineup" to arrayOf<Pair<String, Any?>>("csv" to "number,alt_number,name,genre,package"),
            "put_lineup_key" to arrayOf<Pair<String, Any?>>("openrouter_key" to "k"),
            "build_lineup" to emptyArray<Pair<String, Any?>>(),
            "export_sync" to arrayOf<Pair<String, Any?>>("sections" to JSONArray().put("logins")),
            "import_sync" to arrayOf<Pair<String, Any?>>("data" to JSONObject().put("format", 1).put("sections", JSONObject()))
        )
        for ((type, fields) in requests) {
            assertError(Errors.PIN_REQUIRED, send(type, *fields))
            val withPin = send(type, *(fields + ("pin" to "1234")))
            assertFalse("$type with the PIN", withPin.getString("type") == "error")
        }
    }

    @Test
    fun theRemoteLinksStateAndFavoritesNeverNeedThePin() {
        pairPhone()
        backend.pin = "1234"
        assertEquals("ok", send("key", "key" to "BACK").getString("type"))
        assertEquals("ok", send("open", "link" to "cabletv://live").getString("type"))
        assertEquals("state", send("get_state").getString("type"))
        assertEquals("favorites", send("get_favorites").getString("type"))
    }

    @Test
    fun aWrongPinIsRefusedAndFiveInARowPauseIt() {
        pairPhone()
        backend.pin = "1234"
        repeat(4) { assertError(Errors.WRONG_PIN, send("get_settings", "pin" to "0000")) }
        assertError(Errors.PIN_WAIT, send("get_settings", "pin" to "0000"))
        // The right PIN waits too, and so do the other requests that need it.
        assertError(Errors.PIN_WAIT, send("get_settings", "pin" to "1234"))
        assertError(Errors.PIN_WAIT, send("export_sync", "pin" to "1234", "sections" to JSONArray().put("lock")))
        clock += 30_000
        assertEquals("settings", send("get_settings", "pin" to "1234").getString("type"))
    }

    @Test
    fun putSettingsAnswersSavedWithMessagesAndSettings() {
        pairPhone()
        val reply = send("put_settings", "settings" to JSONObject().put("channels", JSONObject().put("strip_prefixes", true)))
        assertEquals("saved", reply.getString("type"))
        assertEquals("Saved.", reply.getJSONArray("messages").getString(0))
        assertTrue(reply.getJSONObject("settings").getJSONObject("channels").getBoolean("strip_prefixes"))
        assertError(Errors.BAD_REQUEST, send("put_settings"))
    }

    @Test
    fun putLineupNeedsCsvOrTheBuiltInChoice() {
        pairPhone()
        assertError(Errors.BAD_REQUEST, send("put_lineup", "csv" to "  "))
        val reply = send("put_lineup", "builtin" to true)
        assertEquals("saved", reply.getString("type"))
        assertEquals("Lineup saved.", reply.getJSONArray("messages").getString(0))
        assertEquals(7, reply.getJSONObject("lineup").getInt("lineup_channels"))
    }

    @Test
    fun welcomeSaysThatFavoritesCanBeSet() {
        pairPhone()
        val features = send("hello").getJSONArray("features")
        assertEquals(listOf("set_favorite"), (0 until features.length()).map { features.getString(it) })
    }

    @Test
    fun setFavoriteAnswersTheListAndNeedsNoPin() {
        pairPhone()
        backend.pin = "1234"
        val reply = send("set_favorite", "channel_id" to "7", "favorite" to true)
        assertEquals("favorites", reply.getString("type"))
        assertEquals("1", reply.getJSONArray("favorites").getJSONObject(0).getString("id"))
        send("set_favorite", "channel_id" to "7", "favorite" to false)
        assertEquals(listOf("7" to true, "7" to false), backend.favoriteChanges)
    }

    @Test
    fun setFavoriteNeedsAChannelAndAYesOrNo() {
        pairPhone()
        assertError(Errors.BAD_REQUEST, send("set_favorite", "favorite" to true))
        assertError(Errors.BAD_REQUEST, send("set_favorite", "channel_id" to " ", "favorite" to true))
        assertError(Errors.BAD_REQUEST, send("set_favorite", "channel_id" to "7"))
        assertError(Errors.BAD_REQUEST, send("set_favorite", "channel_id" to "7", "favorite" to "maybe"))
        assertTrue(backend.favoriteChanges.isEmpty())
        backend.failWith = CompanionException(Errors.INVALID, "That channel is not in the TV's channel list.")
        assertError(Errors.INVALID, send("set_favorite", "channel_id" to "gone", "favorite" to true))
    }

    @Test
    fun theChannelSurvivesTheNumberingOfRequests() {
        pairPhone()
        val msg = com.dallas.cabletv.data.companion.client.CompanionRequests.setFavorite("abc", true)
        com.dallas.cabletv.data.companion.client.ReplyMatcher().prepare(msg)
        assertEquals("favorites", router.handle(conn, msg).getString("type"))
        assertEquals(listOf("abc" to true), backend.favoriteChanges)
    }

    @Test
    fun exportSyncChecksTheSectionNames() {
        pairPhone()
        assertEquals("sync_data", send("export_sync", "sections" to JSONArray().put("logins").put("lock")).getString("type"))
        assertError(Errors.BAD_REQUEST, send("export_sync"))
        assertError(Errors.BAD_REQUEST, send("export_sync", "sections" to JSONArray()))
        assertError(Errors.BAD_REQUEST, send("export_sync", "sections" to JSONArray().put("webhook")))
    }

    @Test
    fun importSyncChecksTheFormat() {
        pairPhone()
        val good = JSONObject().put("format", 1).put("sections", JSONObject())
        val reply = send("import_sync", "data" to good)
        assertEquals("saved", reply.getString("type"))
        assertEquals("Done.", reply.getJSONArray("messages").getString(0))
        assertError(Errors.UNSUPPORTED, send("import_sync", "data" to JSONObject().put("format", 2).put("sections", JSONObject())))
        assertError(Errors.BAD_REQUEST, send("import_sync", "data" to JSONObject().put("format", 1)))
        assertError(Errors.BAD_REQUEST, send("import_sync"))
    }
}
