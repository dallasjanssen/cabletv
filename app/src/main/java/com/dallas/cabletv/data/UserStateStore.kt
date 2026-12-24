package com.dallas.cabletv.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** The logins that stream addresses carry. Kept out of the saved resume points. */
data class StreamCredentials(val xtreamUser: String, val xtreamPass: String, val jellyfinToken: String)

private const val PH_USER = "@@XU@@"
private const val PH_PASS = "@@XP@@"
private const val PH_TOKEN = "@@JT@@"

private val XTREAM_PATH = Regex("/(movie|series|live|timeshift)/([^/?#]+)/([^/?#]+)/")
private val QUERY_USER = Regex("([?&]username=)[^&#]*")
private val QUERY_PASS = Regex("([?&]password=)[^&#]*")
private val QUERY_TOKEN = Regex("([?&]api_key=)[^&#]*")

/** Replaces credentials in a stream or poster address with placeholders, by the shape of the address. */
fun maskStreamUrl(url: String): String =
    url.replace(XTREAM_PATH) { "/${it.groupValues[1]}/$PH_USER/$PH_PASS/" }
        .replace(QUERY_USER) { it.groupValues[1] + PH_USER }
        .replace(QUERY_PASS) { it.groupValues[1] + PH_PASS }
        .replace(QUERY_TOKEN) { it.groupValues[1] + PH_TOKEN }

private fun encPart(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

/** Puts the real credentials back. Without credentials the placeholders stay, so playback fails instead of leaking. */
fun fillStreamUrl(url: String, credentials: StreamCredentials?): String {
    if (credentials == null) return url
    return url.replace(PH_USER, encPart(credentials.xtreamUser))
        .replace(PH_PASS, encPart(credentials.xtreamPass))
        .replace(PH_TOKEN, credentials.jellyfinToken)
}

/** The preferences file that holds one profile's state. The default profile keeps the original name. */
fun userStatePrefsName(profileId: String): String =
    if (profileId == ProfileStore.DEFAULT_ID) "cabletv_user_state" else "cabletv_user_state_$profileId"

/**
 * Favorites, pinned categories, recently watched channels and on-demand resume points.
 * None of this is secret, so it lives in ordinary preferences.
 */
class UserStateStore(context: Context, profileId: String = ProfileStore.DEFAULT_ID) {

    // The default profile keeps the original file name, so nothing is lost when profiles arrived.
    private val prefs = context.getSharedPreferences(userStatePrefsName(profileId), Context.MODE_PRIVATE)

    /** Set by the app whenever the logins change. Used to fill resume addresses on read. */
    @Volatile var credentials: StreamCredentials? = null

    fun favorites(): Set<String> =
        try { prefs.getStringSet(K_FAV, emptySet())?.toSet() ?: emptySet() } catch (e: Exception) { emptySet() }

    /** Adds or removes a favorite. Returns true when the channel is now a favorite. */
    fun toggleFavorite(channelId: String): Boolean {
        val set = favorites().toMutableSet()
        val added = !set.remove(channelId)
        if (added) set.add(channelId)
        prefs.edit().putStringSet(K_FAV, set).apply()
        return added
    }

    /** Makes a channel a favorite, or stops it being one. Does nothing when it already is so. */
    fun setFavorite(channelId: String, on: Boolean) {
        val before = favorites()
        val after = withFavorite(before, channelId, on)
        if (after != before) prefs.edit().putStringSet(K_FAV, HashSet(after)).apply()
    }

    /** Replaces the favorites with [ids]. Used when sync copies another TV's favorites. */
    fun replaceFavorites(ids: Set<String>) {
        prefs.edit().putStringSet(K_FAV, HashSet(ids)).apply()
    }

    /** Categories kept at the top of the category list. */
    fun pinnedCategories(): Set<String> =
        try { prefs.getStringSet(K_PINNED, emptySet())?.toSet() ?: emptySet() } catch (e: Exception) { emptySet() }

    /** Pins or unpins a category. Returns true when it is now pinned. */
    fun togglePinnedCategory(name: String): Boolean {
        val set = pinnedCategories().toMutableSet()
        val added = !set.remove(name)
        if (added) set.add(name)
        prefs.edit().putStringSet(K_PINNED, set).apply()
        return added
    }

    /** Channel IDs, most recently watched first. */
    fun recents(): List<String> {
        return try {
            val arr = JSONArray(prefs.getString(K_RECENT, "[]") ?: "[]")
            (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotEmpty() }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun addRecent(channelId: String) {
        val list = (listOf(channelId) + recents().filter { it != channelId }).take(MAX_RECENT)
        prefs.edit().putString(K_RECENT, JSONArray(list).toString()).apply()
    }

    /** Remembers where a title was stopped. Near the start or near the end, the position is forgotten. */
    fun saveResume(item: VodItem, positionMs: Long, durationMs: Long) {
        recordSeriesEpisode(item, positionMs, done = durationMs > 0 && positionMs >= durationMs * 9 / 10)
        val all = resumeObject()
        val key = resumeKey(item)
        if (durationMs <= 0 || positionMs < 30_000L || positionMs > durationMs * 0.95) {
            all.remove(key)
            if (durationMs > 0) settle(item, watched = if (positionMs > durationMs * 0.95) true else null)
        } else {
            unsettle(item)
            all.put(
                key,
                JSONObject()
                    .put("id", item.id)
                    .put("name", item.name)
                    .put("year", item.year ?: JSONObject.NULL)
                    .put("poster", maskStreamUrl(item.posterUrl))
                    .put("url", maskStreamUrl(item.streamUrl))
                    .put("type", item.type)
                    .put("source", item.source)
                    .put("season", item.season ?: JSONObject.NULL)
                    .put("episode", item.episode ?: JSONObject.NULL)
                    .put("series", item.seriesName ?: JSONObject.NULL)
                    .put("seriesId", item.seriesId ?: JSONObject.NULL)
                    .put("pos", positionMs)
                    .put("dur", durationMs)
                    .put("at", System.currentTimeMillis())
            )
        }
        prefs.edit().putString(K_RESUME, all.toString()).apply()
    }

    /**
     * Where to start a title: the position saved on this device, else the position the source
     * reports (Jellyfin keeps its own, for titles watched elsewhere). 0 when neither is known.
     */
    fun resumePosition(item: VodItem): Long {
        val local = resumeObject().optJSONObject(resumeKey(item))?.optLong("pos") ?: 0L
        return when {
            local > 0L -> local
            settled(item) != null -> 0L
            else -> item.positionMs
        }
    }

    /** True or false when the title was finished or marked here since [item] was loaded, else null. */
    fun watchedHere(item: VodItem): Boolean? = settled(item)?.watched

    private fun settled(item: VodItem): SettledTitle? {
        val o = settledObject().optJSONObject(resumeKey(item)) ?: return null
        val watched = if (o.has("watched")) o.optBoolean("watched") else null
        return SettledTitle(o.optLong("pos"), o.optBoolean("played"), watched).takeIf { it.appliesTo(item) }
    }

    private fun settle(item: VodItem, watched: Boolean?) {
        val all = settledObject()
        val entry = JSONObject().put("pos", item.positionMs).put("played", item.played)
        // Dropping the saved place does not undo a title having been watched.
        (watched ?: settled(item)?.watched)?.let { entry.put("watched", it) }
        all.put(resumeKey(item), entry)
        prefs.edit().putString(K_SETTLED, all.toString()).apply()
    }

    private fun unsettle(item: VodItem) {
        val all = settledObject()
        if (all.remove(resumeKey(item)) != null) prefs.edit().putString(K_SETTLED, all.toString()).apply()
    }

    private fun settledObject(): JSONObject = try {
        JSONObject(prefs.getString(K_SETTLED, "{}") ?: "{}")
    } catch (e: Exception) {
        JSONObject()
    }

    /** When a title last had its place saved here, in milliseconds since 1970. Zero when it has not. */
    fun playedAt(item: VodItem): Long = resumeObject().optJSONObject(resumeKey(item))?.optLong("at") ?: 0L

    /**
     * Each show's most recent episode played in this app, newest first. [SeriesProgress.done] means
     * it was finished, so the episode after it is the one to pick up.
     */
    fun seriesProgress(): List<SeriesProgress> {
        val all = seriesObject()
        val out = mutableListOf<SeriesProgress>()
        val keys = all.keys()
        while (keys.hasNext()) {
            val o = all.optJSONObject(keys.next()) ?: continue
            out += SeriesProgress(
                source = o.optString("source", "jellyfin"),
                seriesId = o.optString("seriesId"),
                episodeId = o.optString("episodeId"),
                done = o.optBoolean("done"),
                at = o.optLong("at")
            )
        }
        return out.filter { it.seriesId.isNotBlank() && it.episodeId.isNotBlank() }.sortedByDescending { it.at }
    }

    /** Remembers the episode a show was last at. Only episodes played well in, or finished, count. */
    private fun recordSeriesEpisode(item: VodItem, positionMs: Long, done: Boolean) {
        val seriesId = item.seriesId?.takeIf { it.isNotBlank() } ?: return
        if (item.type != "Episode") return
        if (!done && positionMs < 30_000L) return
        val all = seriesObject()
        all.put(
            "${item.source}:$seriesId",
            JSONObject()
                .put("source", item.source)
                .put("seriesId", seriesId)
                .put("episodeId", item.id)
                .put("done", done)
                .put("at", System.currentTimeMillis())
        )
        prefs.edit().putString(K_SERIES, all.toString()).apply()
    }

    private fun seriesObject(): JSONObject = try {
        JSONObject(prefs.getString(K_SERIES, "{}") ?: "{}")
    } catch (e: Exception) {
        JSONObject()
    }

    /** Forgets the saved place for a title, for when it is marked watched or unwatched. */
    fun clearResume(item: VodItem, watched: Boolean) {
        settle(item, watched)
        val all = resumeObject()
        all.remove(resumeKey(item))
        prefs.edit().putString(K_RESUME, all.toString()).apply()
    }

    /** Titles with a saved position, most recently watched first. */
    fun continueWatching(): List<Pair<VodItem, Long>> {
        val all = resumeObject()
        val entries = mutableListOf<Triple<Long, VodItem, Long>>()
        val keys = all.keys()
        while (keys.hasNext()) {
            val o = all.optJSONObject(keys.next()) ?: continue
            val item = VodItem(
                id = o.optString("id"),
                name = o.optString("name"),
                year = if (o.isNull("year")) null else o.optInt("year"),
                overview = null,
                posterUrl = fillStreamUrl(o.optString("poster"), credentials),
                streamUrl = fillStreamUrl(o.optString("url"), credentials),
                type = o.optString("type"),
                source = o.optString("source", "jellyfin"),
                season = if (o.isNull("season")) null else o.optInt("season").takeIf { it > 0 },
                episode = if (o.isNull("episode")) null else o.optInt("episode").takeIf { it > 0 },
                seriesName = if (o.isNull("series")) null else o.optString("series").takeIf { it.isNotBlank() },
                progress = o.optLong("dur").takeIf { it > 0 }?.let { (o.optLong("pos").toFloat() / it).coerceIn(0f, 1f) },
                runtimeMinutes = (o.optLong("dur") / 60_000L).toInt().takeIf { it > 0 },
                seriesId = if (o.isNull("seriesId")) null else o.optString("seriesId").takeIf { it.isNotBlank() }
            )
            entries += Triple(o.optLong("at"), item, o.optLong("pos"))
        }
        return entries.sortedByDescending { it.first }.map { it.second to it.third }
    }

    /** The saved resume points. Plain entries from older versions are masked and rewritten once. */
    private fun resumeObject(): JSONObject {
        val all = try {
            JSONObject(prefs.getString(K_RESUME, "{}") ?: "{}")
        } catch (e: Exception) {
            return JSONObject()
        }
        var changed = false
        val keys = all.keys()
        while (keys.hasNext()) {
            val o = all.optJSONObject(keys.next()) ?: continue
            for (field in listOf("url", "poster")) {
                val value = o.optString(field)
                val masked = maskStreamUrl(value)
                if (masked != value) {
                    o.put(field, masked)
                    changed = true
                }
            }
        }
        if (changed) prefs.edit().putString(K_RESUME, all.toString()).apply()
        return all
    }

    private fun resumeKey(item: VodItem): String = "${item.source}:${item.id}"

    /** Null until this profile has chosen its own hidden list. The shared settings are the fallback. */
    fun hiddenFilters(): String? =
        try { if (prefs.contains(K_HIDDEN)) prefs.getString(K_HIDDEN, "") else null } catch (e: Exception) { null }

    fun setHiddenFilters(value: String) {
        prefs.edit().putString(K_HIDDEN, value).apply()
    }

    /** Goes back to the shared hidden list, so this profile follows the household settings again. */
    fun clearHiddenFilters() {
        prefs.edit().remove(K_HIDDEN).apply()
    }

    fun reminders(): List<Reminder> {
        val all = try {
            val arr = JSONArray(prefs.getString(K_REMIND, "[]") ?: "[]")
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                Reminder(o.optString("channel"), o.optString("name"), o.optString("title"), o.optLong("start"))
            }
        } catch (e: Exception) {
            emptyList()
        }
        return pruneReminders(all, System.currentTimeMillis())
    }

    /** Adds or removes a reminder. Returns true only when the reminder was stored. */
    fun toggleReminder(reminder: Reminder): Boolean {
        val (list, stored) = toggleReminderIn(reminders(), reminder, System.currentTimeMillis())
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("channel", it.channelId).put("name", it.channelName).put("title", it.title).put("start", it.start))
        }
        prefs.edit().putString(K_REMIND, arr.toString()).apply()
        return stored
    }

    private companion object {
        const val K_FAV = "favorites"
        const val K_RECENT = "recent_channels"
        const val K_RESUME = "resume_points"
        const val K_SERIES = "series_progress"
        const val K_SETTLED = "vod_settled"
        const val K_HIDDEN = "hidden_filters"
        const val K_REMIND = "reminders"
        const val K_PINNED = "pinned_categories"
        const val MAX_RECENT = 20
    }
}

/** [ids] with [channelId] in it when [on], and without it otherwise. */
fun withFavorite(ids: Set<String>, channelId: String, on: Boolean): Set<String> =
    if (on) ids + channelId else ids - channelId

/** The most recent episode played for one show. [source] and [seriesId] name the show. */
data class SeriesProgress(
    val source: String,
    val seriesId: String,
    val episodeId: String,
    val done: Boolean,
    val at: Long
)
