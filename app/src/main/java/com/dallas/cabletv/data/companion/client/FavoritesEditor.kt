package com.dallas.cabletv.data.companion.client

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * The phone's view of a TV's favorites. A change shows at once and then goes to the TV. Requests go
 * one at a time, so replies cannot arrive out of order. Tapping again while a change is on its way
 * keeps only the newest choice, which is sent next, so the last tap always wins. When the TV refuses
 * or does not answer, the channel goes back to what the TV last said and [onDone] gets the reason.
 * Everything here runs on the thread of [scope], which has to be a single one, such as the main thread.
 */
class FavoritesEditor(
    private val scope: CoroutineScope,
    private val request: suspend (JSONObject) -> JSONObject,
    /** Called when a change has settled: null when the TV took it, or why it did not. */
    private val onDone: (Exception?) -> Unit
) {
    private class Edit(val name: String, val number: Int, val on: Boolean)

    private val _favorites = MutableStateFlow<List<Favorite>?>(null)

    /** The favorites of every profile on the TV, with the changes on their way applied. Null until the TV has sent them. */
    val favorites: StateFlow<List<Favorite>?> = _favorites

    private val _ids = MutableStateFlow<Set<String>>(emptySet())

    /** The channel ids that are favorites of the profile active on the TV, with the changes on their way applied. */
    val ids: StateFlow<Set<String>> = _ids

    /** What the TV last said, without the changes on their way. */
    private var fromTv: List<Favorite>? = null
    private val edits = LinkedHashMap<String, Edit>()
    private var reloadWanted = false
    private var working = false

    /** Asks the TV for its favorites, after any changes on their way. */
    fun reload() {
        reloadWanted = true
        work()
    }

    /** Makes a channel a favorite or not. [name] and [number] place it in the list until the TV answers. */
    fun set(channelId: String, name: String, on: Boolean, number: Int = 0) {
        edits[channelId] = Edit(name, number, on)
        show()
        work()
    }

    private fun work() {
        if (working) return
        working = true
        scope.launch {
            try {
                while (true) {
                    val next = edits.entries.firstOrNull()
                    if (next != null) send(next.key, next.value) else if (reloadWanted) load() else break
                }
            } finally {
                working = false
            }
        }
    }

    private suspend fun send(id: String, edit: Edit) {
        var problem: Exception? = null
        try {
            fromTv = Favorite.listFrom(request(CompanionRequests.setFavorite(id, edit.on)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = e
        }
        // A newer choice made while waiting stays, and goes out next.
        val settled = edits[id]?.on == edit.on
        if (settled) edits.remove(id)
        show()
        if (!settled) return
        // Without an answer the TV may still have made the change, so ask what it has now.
        if (problem != null) reloadWanted = true
        onDone(problem)
    }

    private suspend fun load() {
        reloadWanted = false
        try {
            fromTv = Favorite.listFrom(request(CompanionRequests.getFavorites()))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The list stays as it was. Pressing a favorite shows the problem if it matters.
        }
        show()
    }

    private fun show() {
        val base = fromTv
        val on = base.orEmpty().filter { it.active }.mapTo(LinkedHashSet()) { it.id }
        edits.forEach { (id, edit) -> if (edit.on) on.add(id) else on.remove(id) }
        _ids.value = on
        _favorites.value = base?.let { withEdits(it) }
    }

    private fun withEdits(base: List<Favorite>): List<Favorite> {
        if (edits.isEmpty()) return base
        val kept = base.filter { edits[it.id]?.on != false }.map { if (it.id in edits) it.copy(active = true) else it }
        val known = base.mapTo(HashSet()) { it.id }
        val added = edits.filter { (id, edit) -> edit.on && id !in known }.map { (id, edit) -> Favorite(id, edit.name, edit.number, null) }
        if (added.isEmpty()) return kept
        // The TV's own order: by number with unnumbered channels last, then by name.
        return (kept + added).sortedWith(compareBy<Favorite>({ it.number <= 0 }, { it.number }, { it.name.lowercase() }))
    }

    companion object {
        /** Shown when the TV's app is from before favorites could be changed from a phone. */
        const val OLD_TV_TEXT = "Update Cable TV on the TV to change favorites from here."
    }
}
