package com.dallas.cabletv.data

import org.json.JSONObject
import java.util.Locale

/**
 * One audio or subtitle track as the server lists it. [playable] is false when the player cannot
 * use it from the file, so choosing it means asking the server to convert.
 */
data class TitleTrack(
    val index: Int,
    val label: String,
    val language: String?,
    val playable: Boolean,
    val isText: Boolean = false,
    /** Kept in a file of its own beside the video. */
    val isExternal: Boolean = false,
    val isDefault: Boolean = false,
    val isForced: Boolean = false
)

/** How the server says to play one title: the file as it is, or [converting] it on the way. */
data class TitlePlan(
    val url: String,
    val converting: Boolean,
    val mediaSourceId: String,
    val playSession: String? = null,
    val audio: List<TitleTrack> = emptyList(),
    val subtitles: List<TitleTrack> = emptyList(),
    /** The audio track in a converted stream, which only carries one. */
    val audioIndex: Int? = null,
    /** The subtitle the server is drawing into the picture, if any. */
    val drawnSubtitle: Int? = null,
    /** An embedded subtitle fetched on its own, because a converted stream leaves subtitles out. */
    val fetchedSubtitle: Int? = null,
    val frameRate: Float? = null
) {
    /** Subtitles to load beside the video. */
    val sideSubtitles: List<TitleTrack>
        get() = subtitles.filter { it.isText && (it.isExternal || it.index == fetchedSubtitle) }

    /** The audio tracks only the server can give: all of them while converting, else what the player cannot decode. */
    val serverAudio: List<TitleTrack> get() = if (converting) audio else audio.filterNot { it.playable }

    /** The subtitles only the server can give, which are the ones not already in the player's own list. */
    val serverSubtitles: List<TitleTrack>
        get() = subtitles.filter { if (converting) !(it.isText && it.isExternal) else !it.playable }
}

/** Why the file is not to be sent as it is, after the player failed on it. */
enum class Convert { No, Sound, Picture }

/** What the viewer, or a failure, asked for on top of the saved languages. */
data class TitleRequest(
    val audio: Int? = null,
    /** A subtitle from [TitlePlan.serverSubtitles]. Null with [captionPicked] means none of those. */
    val caption: Int? = null,
    val captionPicked: Boolean = false,
    val convert: Convert = Convert.No,
    /** Leaves out the subtitles kept beside the video, after one of them may have stopped the title. */
    val noSideSubtitles: Boolean = false
)

/** The body of the request that asks the server how to play a title. */
fun playbackInfoBody(
    userId: String,
    mediaSourceId: String,
    profile: JSONObject,
    audio: Int?,
    draw: Int?,
    convert: Convert
): JSONObject = JSONObject()
    .put("UserId", userId)
    .put("MediaSourceId", mediaSourceId)
    .put("DeviceProfile", profile)
    .put("MaxStreamingBitrate", MAX_STREAM_BITRATE)
    .apply { if (audio != null) put("AudioStreamIndex", audio) }
    // -1 is none. Without it the server may pick one and draw it into the picture, even with captions off.
    .put("SubtitleStreamIndex", draw ?: -1)
    .put("EnableDirectPlay", convert == Convert.No && draw == null)
    .put("EnableDirectStream", convert == Convert.No && draw == null)
    .put("EnableTranscoding", true)
    .put("AllowVideoStreamCopy", convert != Convert.Picture)
    .put("AllowAudioStreamCopy", convert != Convert.Sound)
    .put("AutoOpenLiveStream", false)

/**
 * Reads the server's answer. When it offers no conversion, because this user may not use one, the
 * plan is the file itself, which is what the app always played before. Null when there is no source.
 */
fun parseTitlePlan(json: JSONObject, base: String, itemId: String, fileUrl: String, playableAudio: Set<String>, draw: Int?): TitlePlan? {
    val sources = json.optJSONArray("MediaSources") ?: return null
    val all = (0 until sources.length()).mapNotNull { sources.optJSONObject(it) }
    val source = all.firstOrNull { it.optString("Id").equals(itemId, ignoreCase = true) } ?: all.firstOrNull() ?: return null
    val converted = source.str("TranscodingUrl")?.takeIf { !source.optBoolean("SupportsDirectPlay") }

    val audio = mutableListOf<TitleTrack>()
    val subtitles = mutableListOf<TitleTrack>()
    var frameRate: Float? = null
    val streams = source.optJSONArray("MediaStreams")
    for (i in 0 until (streams?.length() ?: 0)) {
        val o = streams?.optJSONObject(i) ?: continue
        val codec = o.optString("Codec").lowercase()
        when (o.optString("Type")) {
            "Video" -> if (frameRate == null) {
                frameRate = listOf("AverageFrameRate", "RealFrameRate")
                    .map { o.optDouble(it, 0.0).toFloat() }
                    .firstOrNull { it in 1f..240f }
            }
            "Audio" -> track(o)?.let { audio += it.copy(playable = codec in playableAudio) }
            "Subtitle" -> track(o)?.let {
                subtitles += it.copy(playable = if (it.isExternal) it.isText else codec in PLAYABLE_SUBTITLES)
            }
        }
    }
    return TitlePlan(
        url = if (converted != null) base + converted else fileUrl,
        converting = converted != null,
        mediaSourceId = source.str("Id") ?: itemId,
        playSession = json.str("PlaySessionId"),
        audio = audio,
        subtitles = subtitles,
        audioIndex = if (source.has("DefaultAudioStreamIndex")) source.optInt("DefaultAudioStreamIndex", -1).takeIf { it >= 0 } else null,
        drawnSubtitle = draw.takeIf { converted != null },
        frameRate = frameRate
    )
}

private fun track(o: JSONObject): TitleTrack? {
    val index = o.optInt("Index", -1)
    if (index < 0) return null
    return TitleTrack(
        index = index,
        label = o.str("DisplayTitle") ?: "Track $index",
        language = o.str("Language"),
        playable = false,
        isText = o.optBoolean("IsTextSubtitleStream"),
        isExternal = o.optBoolean("IsExternal"),
        isDefault = o.optBoolean("IsDefault"),
        isForced = o.optBoolean("IsForced")
    )
}

/**
 * The audio track to ask the server for so the saved [language] is heard, or null when the plan
 * already gives it or the title does not have it.
 */
fun audioToAskFor(plan: TitlePlan, language: String?): Int? {
    if (language.isNullOrBlank()) return null
    val matches = plan.audio.filter { sameLanguage(it.language, language) }
    val heard = if (plan.converting) matches.any { it.index == plan.audioIndex } else matches.any { it.playable }
    return if (heard) null else matches.firstOrNull()?.index
}

/**
 * The embedded subtitle to bring along in a converted stream, following the [stored] captions
 * choice: null for never chosen, blank for off, [CAPTIONS_ON] for any, or a language. One kept
 * beside the video is loaded anyway, so then there is nothing to bring. Text comes first, because
 * an image has to be drawn into the picture, which converts the whole video. That is only worth it
 * for captions the viewer asked for.
 */
fun captionToBring(plan: TitlePlan, stored: String?): TitleTrack? {
    if (stored != null && stored.isBlank()) return null
    val matches = plan.subtitles.filter {
        when (stored) {
            null -> it.isDefault || it.isForced
            CAPTIONS_ON -> true
            else -> sameLanguage(it.language, stored)
        }
    }
    if (matches.any { it.isText && it.isExternal }) return null
    return matches.firstOrNull { it.isText } ?: matches.firstOrNull().takeIf { stored != null }
}

/** The older three-letter codes that differ from the ones Java knows. Jellyfin sends either. */
private val OLD_CODES = mapOf(
    "alb" to "sqi", "arm" to "hye", "baq" to "eus", "bur" to "mya", "chi" to "zho", "cze" to "ces", "dut" to "nld",
    "fre" to "fra", "geo" to "kat", "ger" to "deu", "gre" to "ell", "ice" to "isl", "mac" to "mkd", "may" to "msa",
    "per" to "fas", "rum" to "ron", "slo" to "slk", "tib" to "bod", "wel" to "cym"
)

/** True when two language codes mean the same language, such as "en" and "eng", or "fre" and "fr-CA". */
fun sameLanguage(a: String?, b: String?): Boolean {
    fun code(raw: String?): String? {
        val t = raw?.trim()?.lowercase()?.substringBefore('-')?.substringBefore('_')
        if (t.isNullOrEmpty() || t == "und") return null
        OLD_CODES[t]?.let { return it }
        return runCatching { Locale.forLanguageTag(t).isO3Language }.getOrNull()?.ifEmpty { null } ?: t
    }
    val first = code(a) ?: return false
    return first == code(b)
}

/** A named point in a title. */
data class Chapter(val name: String, val startMs: Long)

/** An item's `Chapters`. A title with only one has nothing to jump between, so it gives none. */
fun parseChapters(item: JSONObject): List<Chapter> {
    val list = item.optJSONArray("Chapters") ?: return emptyList()
    val out = (0 until list.length()).mapNotNull { i ->
        val o = list.optJSONObject(i) ?: return@mapNotNull null
        val start = o.optLong("StartPositionTicks", -1L)
        if (start < 0L) null else Chapter(o.str("Name") ?: "Chapter ${i + 1}", start / 10_000L)
    }.sortedBy { it.startMs }
    return if (out.size < 2) emptyList() else out
}

/** The chapter playing at [positionMs], or -1 before the first. */
fun chapterAt(chapters: List<Chapter>, positionMs: Long): Int = chapters.indexOfLast { it.startMs <= positionMs }
