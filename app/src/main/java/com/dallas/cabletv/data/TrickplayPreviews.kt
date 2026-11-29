package com.dallas.cabletv.data

import android.graphics.Bitmap
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.util.LruCache

/**
 * Seek thumbnails for one title. Jellyfin packs many thumbnails into each tile image, so this
 * fetches a whole tile once, keeps a few tiles, and decodes only the one thumbnail asked for.
 * [fetchTile] runs off the main thread and returns null when the tile is missing.
 */
class TrickplayPreviews(
    private val info: TrickplayInfo,
    private val fetchTile: (Int) -> ByteArray?
) {
    // Whole tile images are large, so only a few stay in memory.
    private val tiles = LruCache<Int, ByteArray>(3)

    // Single thumbnails are small. Scrubbing back and forth reuses them.
    private val thumbs = LruCache<Int, Bitmap>(60)

    /** The thumbnail for [positionMs], or null when it cannot be read. Call from a background thread. */
    fun thumbnail(positionMs: Long): Bitmap? {
        val at = trickplayTileAt(info, positionMs) ?: return null
        thumbs.get(at.thumb)?.let { return it }
        val bytes = tiles.get(at.tile) ?: fetchTile(at.tile)?.also { tiles.put(at.tile, it) } ?: return null
        val bitmap = decodeRegion(bytes, at) ?: return null
        thumbs.put(at.thumb, bitmap)
        return bitmap
    }

    private fun decodeRegion(bytes: ByteArray, at: TrickplayTile): Bitmap? = try {
        val decoder = BitmapRegionDecoder.newInstance(bytes, 0, bytes.size) ?: return null
        try {
            decoder.decodeRegion(Rect(at.x, at.y, at.x + at.width, at.y + at.height), null)
        } finally {
            decoder.recycle()
        }
    } catch (e: Exception) {
        // A tile that will not decode is the same as one the server does not have.
        null
    }
}
