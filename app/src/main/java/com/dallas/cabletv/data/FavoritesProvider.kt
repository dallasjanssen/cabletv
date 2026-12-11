package com.dallas.cabletv.data

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import com.dallas.cabletv.BuildConfig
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
 *   content://com.dallas.cabletv.favorites/meta              contract version, build, features, busy, profile
 *
 * query and openFile read files and BuildConfig only: no network and no settings store. See docs/lounge-contract.md.
 * Rows never carry a stream address or a login. Pictures are fetched by Cable TV, because their
 * addresses include the Jellyfin login.
 */
class FavoritesProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    private fun checkCaller() {
        val context = context ?: throw SecurityException("No context")
        val caller = callingPackage
        if (caller != context.packageName && caller !in ALLOWED_CALLERS) {
            throw SecurityException("Only the Lounge home screen may read this")
        }
        if (caller != null && caller != context.packageName) runCatching { checkCertificate(context, caller) }
    }

    /**
     * Log only in this release: records the caller's signing certificate so the owner can read it from the debug
     * log, and warns when it differs from LOUNGE_CERT_SHA256. It never blocks the caller.
     */
    private fun checkCertificate(context: android.content.Context, caller: String) {
        if (Build.VERSION.SDK_INT < 28 || certLogged) return
        val actual = callerCertificates(context, caller)
        val expected = BuildConfig.LOUNGE_CERT_SHA256
        if (expected.isBlank()) {
            certLogged = true
            DebugLog.log("provider", "Lounge certificate sha256 = ${actual.joinToString(",")}")
        } else if (!certMatches(expected, actual)) {
            certLogged = true
            DebugLog.log("provider", "Warning: caller $caller certificate ${actual.joinToString(",")} does not match the expected one (allowed, log only).")
        }
    }

    @Suppress("DEPRECATION")
    private fun callerCertificates(context: android.content.Context, caller: String): List<String> {
        val info = context.packageManager.getPackageInfo(caller, PackageManager.GET_SIGNING_CERTIFICATES)
        val signing = info.signingInfo ?: return emptyList()
        val signers = if (signing.hasMultipleSigners()) signing.apkContentsSigners else signing.signingCertificateHistory
        return signers.orEmpty().map { sha256Hex(it.toByteArray()) }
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
            "meta" -> meta(context)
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

    /** One row from the state file and [BuildConfig]. Never starts work. */
    private fun meta(context: android.content.Context): Cursor {
        val state = StateShare.load(context)
        val cursor = MatrixCursor(Contract.META_COLUMNS)
        cursor.addRow(
            arrayOf<Any?>(
                Contract.VERSION, BuildConfig.VERSION_CODE, FEATURES,
                if (state.busy) 1 else 0, state.updatedAt, state.profile,
            )
        )
        cursor.setNotificationUri(context.contentResolver, StateShare.uri(context))
        return cursor
    }

    private fun continueWatching(context: android.content.Context): Cursor {
        val cursor = MatrixCursor(CONTINUE_COLUMNS)
        for (row in ContinueShare.load(context)) {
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
        "meta" -> "vnd.android.cursor.item/vnd.com.dallas.cabletv.meta"
        else -> null
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException("Read only")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("Read only")

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("Read only")

    companion object {
        /** Hex SHA-256 of [bytes], lowercase. */
        fun sha256Hex(bytes: ByteArray): String =
            java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        /** True when [expected] (hex, any case, optional colons) is one of the caller's certificate hashes. */
        fun certMatches(expected: String, actual: List<String>): Boolean {
            val want = expected.replace(":", "").trim().lowercase()
            return actual.any { it.lowercase() == want }
        }

        val ALLOWED_CALLERS = setOf("com.dallas.lounge")
        val COLUMNS = Contract.CHANNEL_COLUMNS
        val CONTINUE_COLUMNS = Contract.CONTINUE_COLUMNS
        const val FEATURES = "channels,last,continue,image,busy"

        @Volatile private var certLogged = false
    }
}
