package com.dallas.cabletv.data

const val CAST_HLS = "application/x-mpegURL"

/**
 * The content type to hand a Chromecast for [url], or null when it cannot play the address at all.
 *
 * The receiver fetches the stream itself and plays HLS, not a raw MPEG-TS stream, and only over http.
 * A playlist address often has no extension, so anything unknown is tried as HLS and the TV
 * reports back if that was wrong.
 */
fun castContentType(url: String): String? {
    if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) return null
    val path = url.substringBefore('?').substringBefore('#').lowercase()
    return when {
        path.endsWith(".ts") -> null
        path.endsWith(".mp4") -> "video/mp4"
        else -> CAST_HLS
    }
}

/**
 * The content type for a movie or episode file, or null when the receiver certainly cannot play it.
 * Not every Chromecast plays Matroska, so the TV reports back when it could not.
 */
fun castTitleType(url: String): String? {
    if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) return null
    return when (url.substringBefore('?').substringBefore('#').substringAfterLast('/').substringAfterLast('.', "").lowercase()) {
        "ts", "avi", "wmv", "flv" -> null
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "m3u8" -> CAST_HLS
        else -> "video/mp4"
    }
}
