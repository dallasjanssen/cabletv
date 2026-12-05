package com.dallas.cabletv.data

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * The channel the viewer last watched, saved where [FavoritesProvider] can hand it to the Lounge home
 * screen while Cable TV isn't running. Same shape as a favorite: no stream address or login.
 */
object LastWatchedShare {
    private const val FILE = "shared_last_watched.json"

    fun uri(context: Context): Uri = Uri.parse("content://${context.packageName}.favorites/last")

    fun build(channel: LiveChannel): SharedFavorite =
        SharedFavorite(channel.id, channel.number, channel.name, FavoritesShare.shareableLogo(channel.logo), channel.epgId)

    /** Saves [channel] and tells Lounge, unless nothing changed. Call off the main thread. */
    fun save(context: Context, channel: SharedFavorite) {
        val file = File(context.filesDir, FILE)
        val text = FavoritesShare.toJson(listOf(channel))
        if (file.exists() && runCatching { file.readText() }.getOrNull() == text) return
        val temp = File(context.filesDir, "$FILE.tmp")
        temp.writeText(text)
        if (!temp.renameTo(file)) {
            file.writeText(text)
            temp.delete()
        }
        context.contentResolver.notifyChange(uri(context), null)
    }

    fun load(context: Context): SharedFavorite? =
        FavoritesShare.fromJson(runCatching { File(context.filesDir, FILE).readText() }.getOrNull()).firstOrNull()
}
