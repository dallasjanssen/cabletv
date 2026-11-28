package com.dallas.cabletv.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/**
 * Channels as JSON. Stream addresses are kept on purpose: they are what the saved list plays, and the
 * file is only read back for the same live login (see [channelCacheKey]).
 */
fun liveChannelsToJson(channels: List<LiveChannel>): JSONArray {
    val arr = JSONArray()
    channels.forEach { c ->
        arr.put(
            JSONObject()
                .put("id", c.id)
                .put("number", c.number)
                .put("name", c.name)
                .put("logo", c.logo ?: JSONObject.NULL)
                .put("group", c.group)
                .put("streamUrl", c.streamUrl)
                .put("epgId", c.epgId ?: JSONObject.NULL)
                .put("catchup", c.catchup)
                .put("archiveDays", c.archiveDays)
                .put("fallbackStreamUrl", c.fallbackStreamUrl ?: JSONObject.NULL)
                .put("catchupType", c.catchupType ?: JSONObject.NULL)
                .put("catchupSource", c.catchupSource ?: JSONObject.NULL)
                .put("origin", c.origin)
        )
    }
    return arr
}

/** Reads the JSON from [liveChannelsToJson]. Entries without an id or a stream address are skipped. */
fun liveChannelsFromJson(arr: JSONArray): List<LiveChannel> =
    (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        val id = o.optString("id")
        val streamUrl = o.optString("streamUrl")
        if (id.isEmpty() || streamUrl.isEmpty()) return@mapNotNull null
        LiveChannel(
            id = id,
            number = o.optInt("number", i + 1),
            name = o.optString("name"),
            logo = nullableString(o, "logo"),
            group = o.optString("group", "Other"),
            streamUrl = streamUrl,
            epgId = nullableString(o, "epgId"),
            catchup = o.optBoolean("catchup", false),
            archiveDays = o.optInt("archiveDays", 0),
            fallbackStreamUrl = nullableString(o, "fallbackStreamUrl"),
            catchupType = nullableString(o, "catchupType"),
            catchupSource = nullableString(o, "catchupSource"),
            origin = o.optString("origin", "xtream")
        )
    }

private fun nullableString(o: JSONObject, key: String): String? =
    if (!o.has(key) || o.isNull(key)) null else o.optString(key).takeIf { it.isNotEmpty() }

/**
 * Identifies the live login a saved list belongs to. The guide address is left out, since it does
 * not change which channels there are. The key is a hash, so the file never shows the password itself.
 */
fun channelCacheKey(xtreamServer: String, xtreamUser: String, xtreamPass: String, m3uUrl: String, stalkerUrl: String, stalkerMac: String): String {
    val text = listOf(xtreamServer, xtreamUser, xtreamPass, m3uUrl, stalkerUrl, stalkerMac).joinToString("\u0000")
    val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { String.format(Locale.US, "%02x", it) }
}

/**
 * The last complete channel list, kept on the device so the next start shows channels at once.
 * The file lives in app storage that is never backed up, because stream addresses carry the login.
 */
class ChannelCache(context: Context) {
    private val file = File(context.noBackupFilesDir, FILE)
    private val lock = Any()

    /** The saved channels for [key], or null when none are saved or the saved list is for another login. */
    fun load(key: String): List<LiveChannel>? = synchronized(lock) {
        try {
            if (!file.exists()) return@synchronized null
            val doc = JSONObject(file.readText())
            if (doc.optString("key") != key) return@synchronized null
            liveChannelsFromJson(doc.optJSONArray("channels") ?: return@synchronized null).takeIf { it.isNotEmpty() }
        } catch (e: Exception) {
            null
        }
    }

    /** Replaces the saved list. An empty list is never saved, so a failed download cannot wipe the last good one. */
    fun save(key: String, channels: List<LiveChannel>) = synchronized(lock) {
        if (channels.isEmpty()) return@synchronized
        try {
            val text = JSONObject()
                .put("key", key)
                .put("savedAt", System.currentTimeMillis())
                .put("channels", liveChannelsToJson(channels))
                .toString()
            val tmp = File(file.parentFile, "$FILE.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        } catch (e: Exception) {
            // The list still shows for this session. It just is not kept for the next start.
        }
    }

    /** Removes the saved list. Used when no live login is set, so the saved channels belong to nobody. */
    fun clear() = synchronized(lock) {
        runCatching { file.delete() }
        Unit
    }

    companion object {
        private const val FILE = "live-channels.json"
    }
}
