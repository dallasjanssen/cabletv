package com.dallas.cabletv.data.companion.client

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FavoritesEditorTest {
    private class Call(val message: JSONObject) {
        val reply = CompletableDeferred<JSONObject>()
        val on: Boolean get() = message.getBoolean("favorite")
    }

    private val calls = mutableListOf<Call>()
    private val results = mutableListOf<Exception?>()

    // Unconfined, so everything runs on the test's thread and each step has finished when a call returns.
    private val editor = FavoritesEditor(
        CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        { m -> Call(m).also { calls += it }.reply.await() },
        { results += it }
    )

    private fun list(vararg favorites: Favorite): JSONObject = JSONObject().put("type", "favorites").put(
        "favorites",
        JSONArray(favorites.map { JSONObject().put("id", it.id).put("name", it.name).put("number", it.number).put("active", it.active) })
    )

    private val espn = Favorite("1", "ESPN", 206, null)
    private val cnn = Favorite("2", "CNN", 202, null)
    private val busy = CompanionException(CompanionException.Kind.REMOTE, "The TV is busy.", "busy")

    private fun loaded(vararg favorites: Favorite) {
        editor.reload()
        calls.last().reply.complete(list(*favorites))
        calls.clear()
    }

    @Test
    fun aChangeShowsAtOnceInItsPlaceAndTheTvsAnswerReplacesIt() {
        loaded(espn)
        editor.set("2", "CNN", true, 202)
        assertEquals(setOf("1", "2"), editor.ids.value)
        assertEquals(listOf("2", "1"), editor.favorites.value!!.map { it.id })
        assertEquals("2", calls.single().message.getString("channel_id"))
        calls.single().reply.complete(list(cnn, espn))
        assertEquals(listOf(cnn, espn), editor.favorites.value)
        assertEquals(listOf<Exception?>(null), results)
    }

    @Test
    fun aFailureGoesBackSaysWhyAndReadsTheListAgain() {
        loaded(espn)
        editor.set("1", "ESPN", false)
        assertTrue(editor.ids.value.isEmpty())
        calls.single().reply.completeExceptionally(busy)
        assertEquals(setOf("1"), editor.ids.value)
        assertEquals(listOf(espn), editor.favorites.value)
        assertEquals(listOf<Exception?>(busy), results)
        assertEquals("get_favorites", calls.last().message.getString("type"))
    }

    @Test
    fun rapidTapsSendOneAtATimeAndEndInTheLastChoice() {
        loaded()
        editor.set("1", "ESPN", true)
        editor.set("1", "ESPN", false)
        editor.set("1", "ESPN", true)
        editor.set("1", "ESPN", false)
        assertEquals(1, calls.size)
        calls[0].reply.complete(list(espn))
        // The first answer says it is a favorite, but the last tap said otherwise.
        assertTrue(editor.ids.value.isEmpty())
        assertEquals(listOf(true, false), calls.map { it.on })
        calls[1].reply.complete(list())
        assertTrue(editor.ids.value.isEmpty())
        assertEquals(2, calls.size)
        assertEquals(listOf<Exception?>(null), results)
    }

    @Test
    fun tapsThatEndWhereTheyBeganSendNothingMore() {
        loaded()
        editor.set("1", "ESPN", true)
        editor.set("1", "ESPN", false)
        editor.set("1", "ESPN", true)
        calls.single().reply.complete(list(espn))
        assertEquals(1, calls.size)
        assertEquals(setOf("1"), editor.ids.value)
    }

    @Test
    fun aFailedFirstTapDoesNotLoseTheLastOne() {
        loaded(espn)
        editor.set("1", "ESPN", false)
        editor.set("1", "ESPN", true)
        calls[0].reply.completeExceptionally(busy)
        assertTrue(results.isEmpty())
        assertTrue(calls[1].on)
        calls[1].reply.complete(list(espn))
        assertEquals(setOf("1"), editor.ids.value)
    }

    @Test
    fun aReloadWaitsForChangesAndDoesNotUndoThem() {
        editor.reload()
        editor.set("2", "CNN", true)
        assertNull(editor.favorites.value)
        assertEquals(setOf("2"), editor.ids.value)
        calls[0].reply.complete(list(espn))
        assertEquals(setOf("1", "2"), editor.ids.value)
        editor.reload()
        assertEquals("set_favorite", calls[1].message.getString("type"))
        calls[1].reply.complete(list(cnn, espn))
        assertEquals("get_favorites", calls[2].message.getString("type"))
    }

    @Test
    fun anotherProfilesFavoriteIsListedButNotStarred() {
        val theirs = espn.copy(active = false)
        loaded(theirs)
        assertEquals(listOf(theirs), editor.favorites.value)
        assertTrue(editor.ids.value.isEmpty())
        editor.set("1", "ESPN", true)
        assertEquals(listOf(espn), editor.favorites.value)
    }

    @Test
    fun anOlderTvSaysNothingAboutFeaturesOrActive() {
        val old = JSONObject("""{"type":"welcome","paired":true,"app_build":1,"protocol":1}""")
        assertFalse(Welcome.fromJson(old).canSetFavorites)
        assertTrue(Welcome.fromJson(old.put("features", JSONArray().put("set_favorite").put("later"))).canSetFavorites)
        val reply = JSONObject("""{"favorites":[{"id":"1","name":"ESPN","number":206}]}""")
        assertEquals(listOf(espn), Favorite.listFrom(reply))
    }
}
