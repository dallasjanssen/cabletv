package com.dallas.cabletv.data

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.FileNotFoundException

/**
 * Read-only data for the Lounge home screen. Only Lounge may read it.
 *
 *   content://com.dallas.cabletv.favorites/channels          the active profile's favorite channels,
 *                                                            with what's on now and next
 *   content://com.dallas.cabletv.favorites/last             the channel last watched (zero or one row),
 *                                                            with what's on now and next
 *   content://com.dallas.cabletv.favorites/continue          Jellyfin's Continue Watching
 *   content://com.dallas.cabletv.favorites/image/<kind>/<id> a Continue Watching picture
 *
 * Rows never carry a stream address or a login. Pictures are fetched by Cable TV, because their
 * addresses include the Jellyfin login.
 */
class FavoritesProvider : ContentProvider() {

    override fun onCreate(): Boolean {
        // Lounge can wake the app through here without opening it, and this talks to Jellyfin too.
        context?.let { JellyfinDevice.install(it) }
        return true
    }

    private fun checkCaller() {
        val context = context ?: throw SecurityException("No context")
        val caller = callingPackage
        if (caller != context.packageName && caller !in ALLOWED_CALLERS) {
            throw SecurityException("Only the Lounge home screen may read this")
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val context = context ?: return null
        checkCaller()
        return when (uri.pathSegments.firstOrNull()) {
            "channels" -> channels(context)
            "last" -> lastWatched(context)
            "continue" -> continueWatching(context)
            else -> null
        }
    }

    private fun channels(context: android.content.Context): Cursor {
        EpgCache.open(context)
        val cursor = MatrixCursor(COLUMNS)
        for (f in FavoritesShare.load(context)) cursor.addRow(channelRow(f))
        cursor.setNotificationUri(context.contentResolver, FavoritesShare.uri(context))
        return cursor
    }

    /** The channel the viewer last watched: zero or one row. */
    private fun lastWatched(context: android.content.Context): Cursor {
        EpgCache.open(context)
        val cursor = MatrixCursor(COLUMNS)
        LastWatchedShare.load(context)?.let { cursor.addRow(channelRow(it)) }
        cursor.setNotificationUri(context.contentResolver, LastWatchedShare.uri(context))
        return cursor
    }

    /** One channel with what's on now and next, in [COLUMNS] order. */
    private fun channelRow(f: SharedFavorite): Array<Any?> {
        val listing = runCatching { EpgCache.nowNext(f.epgId, f.name)?.let { EpgCache.forDisplay(it) } }.getOrNull()
        return arrayOf<Any?>(
            f.id, f.number, f.name, f.logo,
            listing?.now?.title, listing?.now?.start, listing?.now?.end,
            listing?.next?.title, listing?.next?.start,
        )
    }

    private fun continueWatching(context: android.content.Context): Cursor {
        val cursor = MatrixCursor(CONTINUE_COLUMNS)
        for (row in ContinueShare.rows(ContinueShare.items(context))) {
            cursor.addRow(
                arrayOf<Any?>(
                    row.id, row.title, row.subtitle, row.progress, row.minutesLeft,
                    ContinueShare.imageUri(context, row.imageKind, row.id).toString(),
                )
            )
        }
        cursor.setNotificationUri(context.contentResolver, ContinueShare.uri(context))
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val context = context ?: throw FileNotFoundException()
        checkCaller()
        if (mode != "r") throw SecurityException("Read only")
        val segments = uri.pathSegments
        if (segments.size != 3 || segments[0] != "image") throw FileNotFoundException(uri.toString())
        val file = ContinueShare.imageFile(context, segments[1], segments[2]) ?: throw FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String? = when (uri.pathSegments.firstOrNull()) {
        "channels" -> "vnd.android.cursor.dir/vnd.com.dallas.cabletv.favorite"
        "last" -> "vnd.android.cursor.item/vnd.com.dallas.cabletv.favorite"
        "continue" -> "vnd.android.cursor.dir/vnd.com.dallas.cabletv.continue"
        "image" -> "image/jpeg"
        else -> null
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException("Read only")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("Read only")

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("Read only")

    companion object {
        val ALLOWED_CALLERS = setOf("com.dallas.lounge")
        val COLUMNS = arrayOf(
            "id", "number", "name", "logo",
            "now_title", "now_start", "now_end",
            "next_title", "next_start",
        )
        val CONTINUE_COLUMNS = arrayOf("id", "title", "subtitle", "progress", "minutes_left", "image")
    }
}
