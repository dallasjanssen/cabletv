package com.dallas.cabletv.data

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.AudioCapabilities
import org.json.JSONArray
import org.json.JSONObject

/** The largest picture one video format can be decoded at, and whether 10-bit color works. */
data class VideoSupport(val maxWidth: Int, val maxHeight: Int, val tenBit: Boolean)

/** What this device can play. Formats go by the names Jellyfin uses for them. */
data class DeviceSupport(
    val video: Map<String, VideoSupport>,
    val audio: Set<String>,
    /** A receiver or TV takes Dolby Digital as it is, so converted sound can stay surround. */
    val dolbyOutput: Boolean = false,
    val dolbyVision: Boolean = false,
    /** Dolby Vision from a disc, which carries a second video layer. */
    val dolbyVisionDualLayer: Boolean = false
)

/** High enough for a 4K disc copy. Jellyfin converts anything above it. */
internal const val MAX_STREAM_BITRATE = 150_000_000

private const val PLAYABLE_CONTAINERS = "mkv,matroska,webm,mp4,m4v,mov,3gp,3g2,ts,mpegts,mpg,mpeg,vob,avi,flv"

/** Subtitle formats the player draws by itself when they are inside the file. */
internal val PLAYABLE_SUBTITLES =
    setOf("subrip", "srt", "ass", "ssa", "webvtt", "vtt", "mov_text", "ttml", "pgssub", "pgs", "dvbsub", "dvb_subtitle")

/**
 * The device profile Jellyfin reads to choose between sending the file as it is and converting it.
 * No rule is marked required, so a detail the server does not know never forces a conversion.
 */
fun deviceProfile(support: DeviceSupport): JSONObject {
    val codecRules = JSONArray()
    for ((codec, video) in support.video) {
        val rules = JSONArray()
            .put(rule("LessThanEqual", "Width", video.maxWidth.toString()))
            .put(rule("LessThanEqual", "Height", video.maxHeight.toString()))
        if (!video.tenBit) rules.put(rule("LessThanEqual", "VideoBitDepth", "8"))
        when (codec) {
            "h264" -> rules.put(
                rule("EqualsAny", "VideoProfile", "high|main|baseline|constrained baseline" + if (video.tenBit) "|high 10" else "")
            )
            "hevc" -> rules.put(rule("EqualsAny", "VideoProfile", "main|main 10"))
        }
        if (codec == "hevc" || codec == "av1") {
            rules.put(rule("EqualsAny", "VideoRangeType", videoRanges(support, pureDolbyVision = support.dolbyVision)))
        }
        codecRules.put(JSONObject().put("Type", "Video").put("Codec", codec).put("Conditions", rules))
    }
    if ("hevc" in support.video && support.dolbyVision) {
        // The player cannot see Dolby Vision inside MPEG-TS, so such a picture goes in MP4 pieces instead.
        codecRules.put(
            JSONObject().put("Type", "Video").put("Codec", "hevc").put("Container", "ts")
                .put("Conditions", JSONArray().put(rule("EqualsAny", "VideoRangeType", videoRanges(support, pureDolbyVision = false))))
        )
    }

    // The first format named is the one the server converts to. Any of them can be passed along unchanged.
    val videoTargets = if ("hevc" in support.video) "h264,hevc" else "h264"
    val dolby = listOf("ac3", "eac3").filter { it in support.audio }
    val audioTargets = (if (support.dolbyOutput) dolby + "aac" else listOf("aac") + dolby) + "mp3"
    val conversions = JSONArray()
    for (container in listOf("ts", "mp4")) {
        conversions.put(
            JSONObject()
                .put("Type", "Video").put("Context", "Streaming").put("Protocol", "hls").put("Container", container)
                .put("VideoCodec", videoTargets).put("AudioCodec", audioTargets.joinToString(","))
                .put("MaxAudioChannels", "6")
        )
    }

    return JSONObject()
        .put("Name", "Cable TV")
        .put("MaxStreamingBitrate", MAX_STREAM_BITRATE)
        .put("MaxStaticBitrate", MAX_STREAM_BITRATE)
        .put(
            "DirectPlayProfiles",
            JSONArray().put(
                JSONObject().put("Type", "Video").put("Container", PLAYABLE_CONTAINERS)
                    .put("VideoCodec", support.video.keys.joinToString(","))
                    .put("AudioCodec", support.audio.joinToString(","))
            )
        )
        .put("TranscodingProfiles", conversions)
        .put("CodecProfiles", codecRules)
        .put("SubtitleProfiles", JSONArray().put(JSONObject().put("Format", "vtt").put("Method", "External")))
}

private fun rule(condition: String, property: String, value: String): JSONObject =
    JSONObject().put("Condition", condition).put("Property", property).put("Value", value).put("IsRequired", false)

/**
 * The HDR kinds to accept, as a list of the good ones: a server skips a name it does not know in
 * such a list, but fails a rule that only excludes one. Most Dolby Vision has an ordinary HDR
 * picture underneath. The pure kind does not, and shows wrong colors without a Dolby decoder.
 */
private fun videoRanges(support: DeviceSupport, pureDolbyVision: Boolean): String = buildList {
    addAll(listOf("SDR", "HDR10", "HDR10Plus", "HLG", "DOVIWithHDR10", "DOVIWithHLG", "DOVIWithSDR", "DOVIWithHDR10Plus"))
    if (pureDolbyVision) add("DOVI")
    if (support.dolbyVisionDualLayer) addAll(listOf("DOVIWithEL", "DOVIWithELHDR10Plus"))
}.joinToString("|")

/** A software decoder is too slow for a 4K picture on a TV, so it only counts up to this size. */
private const val SOFTWARE_MAX_WIDTH = 1920
private const val SOFTWARE_MAX_HEIGHT = 1088

private val VIDEO_MIMES = mapOf(
    "h264" to MimeTypes.VIDEO_H264,
    "hevc" to MimeTypes.VIDEO_H265,
    "av1" to MimeTypes.VIDEO_AV1,
    "vp9" to MimeTypes.VIDEO_VP9,
    "vp8" to MimeTypes.VIDEO_VP8,
    "mpeg2video" to MimeTypes.VIDEO_MPEG2,
    "mpeg4" to MimeTypes.VIDEO_MP4V,
    "vc1" to MimeTypes.VIDEO_VC1
)

/** Sound formats that need a decoder on the device, or a receiver that takes them as they are. */
private class SoundFormat(val names: List<String>, val mime: String, val encoding: Int? = null)

private val SOUND_FORMATS = listOf(
    SoundFormat(listOf("ac3"), MimeTypes.AUDIO_AC3, C.ENCODING_AC3),
    SoundFormat(listOf("eac3"), MimeTypes.AUDIO_E_AC3, C.ENCODING_E_AC3),
    SoundFormat(listOf("dts", "dca"), MimeTypes.AUDIO_DTS, C.ENCODING_DTS),
    SoundFormat(listOf("truehd", "mlp"), MimeTypes.AUDIO_TRUEHD, C.ENCODING_DOLBY_TRUEHD),
    SoundFormat(listOf("mp2"), MimeTypes.AUDIO_MPEG_L2),
    SoundFormat(listOf("alac"), MimeTypes.AUDIO_ALAC)
)

/** Every Android device plays these. */
private val ALWAYS_AUDIO = listOf("aac", "mp3", "flac", "opus", "vorbis", "pcm_s16le", "pcm_s24le")

/** The codec profiles that mean 10-bit color, from Android's MediaCodecInfo.CodecProfileLevel. */
private val TEN_BIT_PROFILES = mapOf(
    "h264" to setOf(0x10),
    "hevc" to setOf(0x2, 0x1000, 0x2000),
    "av1" to setOf(0x2, 0x1000, 0x2000),
    "vp9" to setOf(0x4, 0x8, 0x1000, 0x2000, 0x4000, 0x8000)
)

/** Looks at the decoders and the sound output. The output can change, such as when a receiver turns on, so ask each time. */
fun deviceSupport(context: Context, options: PlayerOptions): DeviceSupport {
    val decoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        .filter { !it.isEncoder && !(options.amlogicFix && isAmlogicCodec(it.name)) }

    fun able(mime: String): List<Pair<MediaCodecInfo, MediaCodecInfo.CodecCapabilities>> = decoders.mapNotNull { info ->
        val type = info.supportedTypes.firstOrNull { it.equals(mime, ignoreCase = true) } ?: return@mapNotNull null
        runCatching { info to info.getCapabilitiesForType(type) }.getOrNull()
    }

    val video = linkedMapOf<String, VideoSupport>()
    for ((codec, mime) in VIDEO_MIMES) {
        val found = able(mime)
        val chip = found.filterNot { (info, _) -> isSoftwareCodec(info.name) }
        val sizes = chip.ifEmpty { found }.mapNotNull { (_, caps) -> caps.videoCapabilities }
        val width = sizes.maxOfOrNull { it.supportedWidths.upper } ?: continue
        val height = sizes.maxOfOrNull { it.supportedHeights.upper } ?: continue
        val deep = TEN_BIT_PROFILES[codec].orEmpty()
        video[codec] = VideoSupport(
            maxWidth = if (chip.isEmpty()) minOf(width, SOFTWARE_MAX_WIDTH) else width,
            maxHeight = if (chip.isEmpty()) minOf(height, SOFTWARE_MAX_HEIGHT) else height,
            tenBit = chip.ifEmpty { found }.any { (_, caps) -> caps.profileLevels.any { it.profile in deep } }
        )
    }

    val output = runCatching {
        AudioCapabilities.getCapabilities(
            context,
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            null
        )
    }.getOrNull()
    fun sent(encoding: Int?) = encoding != null && output?.supportsEncoding(encoding) == true
    val audio = ALWAYS_AUDIO + SOUND_FORMATS.filter { sent(it.encoding) || able(it.mime).isNotEmpty() }.flatMap { it.names }

    val dolby = able(MimeTypes.VIDEO_DOLBY_VISION)
    return DeviceSupport(
        video = video,
        audio = audio.toSet(),
        dolbyOutput = sent(C.ENCODING_AC3),
        dolbyVision = dolby.isNotEmpty(),
        dolbyVisionDualLayer = dolby.any { (_, caps) ->
            caps.profileLevels.any { it.profile == MediaCodecInfo.CodecProfileLevel.DolbyVisionProfileDvheDtb }
        }
    )
}
