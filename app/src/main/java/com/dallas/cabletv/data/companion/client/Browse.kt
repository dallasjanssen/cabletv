package com.dallas.cabletv.data.companion.client

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/** One programme as the TV's guide lists it. Times are epoch milliseconds, and 0 when the TV did not say. */
data class BrowseProgram(
    val title: String,
    val startMs: Long,
    val endMs: Long,
    val desc: String,
    val onNow: Boolean
) {
    companion object {
        fun fromJson(json: JSONObject): BrowseProgram = BrowseProgram(
            title = json.optString("title"),
            startMs = instantMs(json.optString("start")),
            endMs = instantMs(json.optString("end")),
            desc = json.optString("desc"),
            onNow = json.optBoolean("on_now")
        )
    }
}

/** A channel with what is on now and what is next. [now] and [next] are null when the guide has nothing. */
data class GuideChannel(
    val id: String,
    val number: Int,
    val name: String,
    val locked: Boolean,
    val now: BrowseProgram?,
    val next: BrowseProgram?
) {
    companion object {
        fun fromJson(json: JSONObject): GuideChannel = GuideChannel(
            id = json.optString("id"),
            number = json.optInt("number"),
            name = json.optString("name"),
            locked = json.optBoolean("locked"),
            now = json.optJSONObject("now")?.let { BrowseProgram.fromJson(it) },
            next = json.optJSONObject("next")?.let { BrowseProgram.fromJson(it) }
        )
    }
}

/** A movie or show. [mediaType] and [source] go back to the TV with the request that opens it. */
data class TitleItem(
    val id: String,
    val source: String,
    val mediaType: String,
    val name: String,
    val year: Int?,
    val locked: Boolean,
    /** The poster's address. Null when the title has none, is locked, or the TV runs an older build. */
    val image: String? = null
) {
    /** Names this title in a list. Two sources can use the same id. */
    val key: String get() = "$source:$mediaType:$id"

    companion object {
        fun fromJson(json: JSONObject): TitleItem = TitleItem(
            id = json.optString("id"),
            source = json.optString("source"),
            mediaType = json.optString("media_type"),
            name = json.optString("name"),
            year = json.optInt("year", 0).takeIf { it > 0 },
            locked = json.optBoolean("locked"),
            image = json.optString("image").takeIf { it.isNotBlank() }
        )
    }
}

/** One channel's row in the guide grid: its programmes in the window the TV sent. */
data class GridChannel(
    val id: String,
    val number: Int,
    val name: String,
    val locked: Boolean,
    val programs: List<BrowseProgram>
) {
    companion object {
        fun fromJson(json: JSONObject): GridChannel = GridChannel(
            id = json.optString("id"),
            number = json.optInt("number"),
            name = json.optString("name"),
            locked = json.optBoolean("locked"),
            programs = json.optJSONArray("programs").objects { BrowseProgram.fromJson(it) }
        )
    }
}

/**
 * The guide grid: the category names, the window the rows cover, how many channels the category
 * has, and the channels loaded so far.
 */
data class GridPage(
    val groups: List<String>,
    val group: String,
    val startMs: Long,
    val endMs: Long,
    val total: Int,
    val channels: List<GridChannel>
) {
    /** This grid with [next], the page of channels after it. A channel the grid already has is not added again. */
    fun withMoreChannels(next: GridPage): GridPage {
        val known = channels.map { it.id }.toSet()
        val added = next.channels.filter { it.id !in known }.distinctBy { it.id }
        // A page with nothing new means the end was reached, whatever the count says.
        return copy(channels = channels + added, total = if (added.isEmpty()) channels.size else next.total)
    }

    /** This grid with the programmes of [later], the window that starts where this one ends. */
    fun withLater(later: GridPage): GridPage {
        val more = later.channels.associateBy { it.id }
        return copy(
            endMs = maxOf(endMs, later.endMs),
            channels = channels.map { ch ->
                val extra = more[ch.id] ?: return@map ch
                // A programme that crosses the edge is in both windows.
                ch.copy(programs = (ch.programs + extra.programs).distinctBy { it.startMs to it.title })
            }
        )
    }

    companion object {
        fun fromJson(json: JSONObject): GridPage = GridPage(
            groups = json.optJSONArray("groups").strings(),
            group = json.optString("group"),
            startMs = json.optLong("start_ms"),
            endMs = json.optLong("end_ms"),
            total = json.optInt("total"),
            channels = json.optJSONArray("channels").objects { GridChannel.fromJson(it) }
        )
    }
}

/** What a search found. */
data class SearchResults(val channels: List<GuideChannel>, val titles: List<TitleItem>)

/** The movies or shows loaded so far, and how many the TV has in all. */
data class LibraryPage(val items: List<TitleItem>, val total: Int) {
    /** This list with [next], the page after it. A page with nothing new ends the list. */
    fun withMore(next: LibraryPage): LibraryPage {
        val known = items.map { it.key }.toSet()
        val added = next.items.filter { it.key !in known }.distinctBy { it.key }
        return LibraryPage(items + added, if (added.isEmpty()) items.size else next.total)
    }
}

/** Each object in the array, in order. Entries that are not objects are skipped. */
fun <T> JSONArray?.objects(parse: (JSONObject) -> T): List<T> {
    if (this == null) return emptyList()
    return (0 until length()).mapNotNull { optJSONObject(it)?.let(parse) }
}

/** Each text entry in the array, in order. Entries that are not text are read as they come. */
fun JSONArray?.strings(): List<String> {
    if (this == null) return emptyList()
    return (0 until length()).map { optString(it) }
}

private fun instantMs(text: String): Long = runCatching { Instant.parse(text).toEpochMilli() }.getOrDefault(0L)
