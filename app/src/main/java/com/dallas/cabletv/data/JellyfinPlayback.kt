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

/** The names are the ones Jellyfin uses, and [number] is how some versions send them instead. */
enum class SegmentKind(val number: Int, val label: String, val skipLabel: String) {
    Intro(5, "Intros", "Skip intro"),
    Outro(4, "Credits", "Skip credits"),
    Recap(3, "Recaps", "Skip recap"),
    Preview(2, "Previews", "Skip preview"),
    Commercial(1, "Commercials", "Skip commercials")
}

/** What to do when playback reaches a part that can be skipped. */
enum class SegmentAction(val label: String) {
    Ask("Show a button"),
    Skip("Skip automatically"),
    Ignore("Do nothing");

    fun next(): SegmentAction = entries[(ordinal + 1) % entries.size]
}

/** Reads Jellyfin's media segments. A type this app does not know is dropped. */
fun parseSegments(json: JSONObject): List<PlaybackSegment> {
    val items: JSONArray = json.optJSONArray("Items") ?: return emptyList()
    val out = mutableListOf<PlaybackSegment>()
    for (i in 0 until items.length()) {
        val o = items.optJSONObject(i) ?: continue
        val raw = o.opt("Type")
        val kind = SegmentKind.entries.firstOrNull {
            if (raw is Number) raw.toInt() == it.number else it.name.equals(raw as? String, ignoreCase = true)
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

/** The device the server sees for a cast, so stopping one does not touch the phone's own playback. */
const val JELLYFIN_CAST_DEVICE = "cabletv-cast"

/** An audio or subtitle track. A subtitle that is not text has to be drawn into the picture by the server. */
data class JellyfinTrack(
    val index: Int,
    val name: String,
    val isDefault: Boolean = false,
    val isForced: Boolean = false,
    val isText: Boolean = false
)

data class CastStreams(val mediaSourceId: String, val audio: List<JellyfinTrack>, val subtitles: List<JellyfinTrack>)

fun parseCastStreams(item: JSONObject, itemId: String): CastStreams {
    val source = item.optJSONArray("MediaSources")?.optJSONObject(0)
    val streams = source?.optJSONArray("MediaStreams")
    val audio = mutableListOf<JellyfinTrack>()
    val subtitles = mutableListOf<JellyfinTrack>()
    for (i in 0 until (streams?.length() ?: 0)) {
        val o = streams?.optJSONObject(i) ?: continue
        val index = o.optInt("Index", -1)
        if (index < 0) continue
        val track = JellyfinTrack(
            index = index,
            name = o.optString("DisplayTitle").ifBlank { "Track $index" },
            isDefault = o.optBoolean("IsDefault"),
            isForced = o.optBoolean("IsForced"),
            isText = o.optBoolean("IsTextSubtitleStream")
        )
        when (o.optString("Type")) {
            "Audio" -> audio += track
            "Subtitle" -> subtitles += track
        }
    }
    return CastStreams(source?.optString("Id")?.ifBlank { null } ?: itemId, audio, subtitles)
}

/**
 * HLS for a Chromecast. The server repackages H.264 video as it is and converts anything else,
 * with stereo AAC sound.
 */
fun jellyfinCastUrl(
    base: String,
    itemId: String,
    mediaSourceId: String,
    token: String,
    playSession: String,
    audioIndex: Int?,
    burnSubtitle: Int?
): String = buildString {
    append("$base/Videos/$itemId/master.m3u8?MediaSourceId=$mediaSourceId&api_key=$token")
    append("&DeviceId=$JELLYFIN_CAST_DEVICE&PlaySessionId=$playSession")
    append("&VideoCodec=h264&AudioCodec=aac&TranscodingMaxAudioChannels=2&SegmentContainer=ts")
    append("&VideoBitrate=20000000&AudioBitrate=192000&MaxWidth=1920")
    if (audioIndex != null) append("&AudioStreamIndex=$audioIndex")
    if (burnSubtitle != null) append("&SubtitleStreamIndex=$burnSubtitle&SubtitleMethod=Encode")
}
