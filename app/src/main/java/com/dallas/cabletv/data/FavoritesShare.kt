package com.dallas.cabletv.data

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One favorite channel as the Lounge home screen sees it. Never a stream address or a login. */
data class SharedFavorite(
    val id: String,
    val number: Int,
    val name: String,
    val logo: String?,
    val epgId: String?,
)

/**
 * The active profile's favorite channels, saved where [FavoritesProvider] can hand them to the Lounge
 * home screen while Cable TV isn't running. The channel list only exists in memory once Cable TV has
 * loaded it, so a copy of the favorites is written whenever the channels or favorites change.
 */
object FavoritesShare {
    private const val FILE = "shared_favorites.json"

    fun uri(context: Context): Uri = Uri.parse("content://${context.packageName}.favorites/channels")

    /** The favorites in channel-list order. */
    fun build(channels: List<LiveChannel>, favorites: Set<String>): List<SharedFavorite> =
        channels.filter { it.id in favorites }.map {
            SharedFavorite(it.id, it.number, it.name, shareableLogo(it.logo), it.epgId)
        }

    /** A logo address is shared only when it is a web address that carries no login. */
    fun shareableLogo(url: String?): String? =
        url?.takeIf { (it.startsWith("http://") || it.startsWith("https://")) && maskStreamUrl(it) == it }

    fun toJson(list: List<SharedFavorite>): String = JSONArray().apply {
        list.forEach { f ->
            put(JSONObject().apply {
                put("id", f.id)
                put("number", f.number)
                put("name", f.name)
                f.logo?.let { put("logo", it) }
                f.epgId?.let { put("epgId", it) }
            })
        }
    }.toString()

    fun fromJson(text: String?): List<SharedFavorite> {
        if (text.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(text)
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                SharedFavorite(
                    id = id,
                    number = o.optInt("number"),
                    name = o.optString("name"),
                    logo = o.optString("logo").takeIf { it.isNotEmpty() },
                    epgId = o.optString("epgId").takeIf { it.isNotEmpty() },
                )
            }
        }.getOrDefault(emptyList())
    }

    /** Saves [list] and tells Lounge, unless nothing changed. Call off the main thread. */
    fun save(context: Context, list: List<SharedFavorite>) {
        val file = File(context.filesDir, FILE)
        val text = toJson(list)
        if (file.exists() && runCatching { file.readText() }.getOrNull() == text) return
        val temp = File(context.filesDir, "$FILE.tmp")
        temp.writeText(text)
        if (!temp.renameTo(file)) {
            file.writeText(text)
            temp.delete()
        }
        context.contentResolver.notifyChange(uri(context), null)
    }

    fun load(context: Context): List<SharedFavorite> =
        fromJson(runCatching { File(context.filesDir, FILE).readText() }.getOrNull())
}
