package com.dallas.cabletv.data

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri

/**
 * Read-only list of the active profile's favorite channels for the Lounge home screen, with what is
 * on now and next from the saved guide. Only Lounge may read it. Rows hold the channel id, number,
 * name and logo address, never a stream address or a login.
 *
 *   content://com.dallas.cabletv.favorites/channels
 */
class FavoritesProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val context = context ?: return null
        val caller = callingPackage
        if (caller != context.packageName && caller !in ALLOWED_CALLERS) {
            throw SecurityException("Favorites are only shared with the Lounge home screen")
        }

        EpgCache.open(context)
        val cursor = MatrixCursor(COLUMNS)
        for (f in FavoritesShare.load(context)) {
            val listing = runCatching { EpgCache.nowNext(f.epgId, f.name)?.let { EpgCache.forDisplay(it) } }.getOrNull()
            cursor.addRow(
                arrayOf<Any?>(
                    f.id, f.number, f.name, f.logo,
                    listing?.now?.title, listing?.now?.start, listing?.now?.end,
                    listing?.next?.title, listing?.next?.start,
                )
            )
        }
        cursor.setNotificationUri(context.contentResolver, FavoritesShare.uri(context))
        return cursor
    }

    override fun getType(uri: Uri): String = "vnd.android.cursor.dir/vnd.com.dallas.cabletv.favorite"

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
    }
}
