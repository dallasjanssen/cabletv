package com.dallas.cabletv.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * The seek thumbnails Jellyfin makes for a title. Each tile image holds [tileWidth] by [tileHeight]
 * thumbnails, [width] by [height] pixels each, one every [intervalMs]. Jellyfin needs trickplay turned
 * on for the library before these exist.
 */
data class TrickplayInfo(
    val width: Int,
    val height: Int,
    val tileWidth: Int,
    val tileHeight: Int,
    val count: Int,
    val intervalMs: Long
) {
    val perTile: Int get() = tileWidth * tileHeight
}

/** Where the thumbnail for one moment sits: which tile image, and the rectangle inside it. */
data class TrickplayTile(val tile: Int, val x: Int, val y: Int, val width: Int, val height: Int, val thumb: Int)

/** Finds the thumbnail for [positionMs], clamped to the strip. Null when the strip is unusable. */
fun trickplayTileAt(info: TrickplayInfo, positionMs: Long): TrickplayTile? {
    if (info.count <= 0 || info.intervalMs <= 0L || info.perTile <= 0 || info.width <= 0 || info.height <= 0) return null
    val thumb = (positionMs.coerceAtLeast(0L) / info.intervalMs).coerceAtMost(info.count - 1L).toInt()
    val tile = thumb / info.perTile
    val within = thumb % info.perTile
    return TrickplayTile(
        tile = tile,
        x = (within % info.tileWidth) * info.width,
        y = (within / info.tileWidth) * info.height,
        width = info.width,
        height = info.height,
        thumb = thumb
    )
}

/**
 * Reads the strip for [mediaSourceId] from an item's `Trickplay` field, choosing the width nearest
 * [preferWidth] so the preview is sharp without being large. Null when the server sent none.
 */
fun parseTrickplay(item: JSONObject, mediaSourceId: String, preferWidth: Int = 320): TrickplayInfo? {
    val sources = item.optJSONObject("Trickplay") ?: return null
    val source = sources.optJSONObject(mediaSourceId) ?: run {
        val keys = sources.keys()
        if (keys.hasNext()) sources.optJSONObject(keys.next()) else null
    } ?: return null
    val widths = source.keys()
    var best: TrickplayInfo? = null
    while (widths.hasNext()) {
        val o = source.optJSONObject(widths.next()) ?: continue
        val info = TrickplayInfo(
            width = o.optInt("Width"),
            height = o.optInt("Height"),
            tileWidth = o.optInt("TileWidth"),
            tileHeight = o.optInt("TileHeight"),
            count = o.optInt("ThumbnailCount"),
            intervalMs = o.optLong("Interval")
        )
        if (info.width <= 0 || info.height <= 0 || info.tileWidth <= 0 || info.tileHeight <= 0 || info.count <= 0 || info.intervalMs <= 0L) continue
        val current = best
        if (current == null || kotlin.math.abs(info.width - preferWidth) < kotlin.math.abs(current.width - preferWidth)) best = info
    }
    return best
}

/** A part of the title the viewer can skip over. Times are milliseconds from the start. */
data class PlaybackSegment(val kind: SegmentKind, val startMs: Long, val endMs: Long)

enum class SegmentKind { Intro, Outro }

/**
 * Intro and outro markers from Jellyfin's media segments. Jellyfin sends types as names ("Intro") or
 * as numbers (5 for Intro, 4 for Outro), so both are read. Anything else is dropped.
 */
fun parseSegments(json: JSONObject): List<PlaybackSegment> {
    val items: JSONArray = json.optJSONArray("Items") ?: return emptyList()
    val out = mutableListOf<PlaybackSegment>()
    for (i in 0 until items.length()) {
        val o = items.optJSONObject(i) ?: continue
        val kind = when (val raw = o.opt("Type")) {
            is Number -> when (raw.toInt()) {
                5 -> SegmentKind.Intro
                4 -> SegmentKind.Outro
                else -> null
            }
            is String -> when (raw.lowercase()) {
                "intro" -> SegmentKind.Intro
                "outro" -> SegmentKind.Outro
                else -> null
            }
            else -> null
        } ?: continue
        val start = o.optLong("StartTicks", -1L) / 10_000L
        val end = o.optLong("EndTicks", -1L) / 10_000L
        if (start < 0L || end <= start) continue
        out += PlaybackSegment(kind, start, end)
    }
    return out.sortedBy { it.startMs }
}

/** The segment playback is inside at [positionMs], if any. */
fun activeSegment(segments: List<PlaybackSegment>, positionMs: Long): PlaybackSegment? =
    segments.firstOrNull { positionMs >= it.startMs && positionMs < it.endMs }

/**
 * The earliest date a Next Up show can have been watched, in the form Jellyfin reads. Null for no
 * limit, which is the zero setting.
 */
fun nextUpCutoff(days: Int, now: Instant = Instant.now()): String? =
    if (days <= 0) null else now.minus(days.toLong(), ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS).toString()
