package com.dallas.cabletv.data

import android.content.Context

/** How big subtitles are on movies and shows. */
enum class SubtitleSize(val label: String, val scale: Float) {
    Small("Small", 0.75f),
    Medium("Medium", 1f),
    Large("Large", 1.5f);

    fun next(): SubtitleSize = values()[(ordinal + 1) % values().size]

    companion object {
        fun fromName(name: String?): SubtitleSize = values().firstOrNull { it.name == name } ?: Medium
    }
}

/** What sits behind subtitle text: an outline around each letter, or a solid black box. */
enum class SubtitleLook(val label: String) {
    Outline("Outline"),
    Box("Black background");

    fun next(): SubtitleLook = values()[(ordinal + 1) % values().size]

    companion object {
        fun fromName(name: String?): SubtitleLook = values().firstOrNull { it.name == name } ?: Outline
    }
}

data class SubtitleStyle(val size: SubtitleSize = SubtitleSize.Medium, val look: SubtitleLook = SubtitleLook.Outline)

/**
 * Viewing choices for movies and shows that are not picture settings. Kept in ordinary preferences,
 * since none of it is a secret.
 */
class VodPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun subtitleStyle(): SubtitleStyle = SubtitleStyle(
        size = SubtitleSize.fromName(prefs.getString(K_SUBTITLE_SIZE, null)),
        look = SubtitleLook.fromName(prefs.getString(K_SUBTITLE_LOOK, null))
    )

    fun saveSubtitleStyle(style: SubtitleStyle) {
        prefs.edit()
            .putString(K_SUBTITLE_SIZE, style.size.name)
            .putString(K_SUBTITLE_LOOK, style.look.name)
            .apply()
    }

    fun segmentAction(kind: SegmentKind): SegmentAction {
        val saved = prefs.getString(K_SEGMENT + kind.name, null)
        return SegmentAction.entries.firstOrNull { it.name == saved } ?: SegmentAction.Ask
    }

    fun saveSegmentAction(kind: SegmentKind, action: SegmentAction) {
        prefs.edit().putString(K_SEGMENT + kind.name, action.name).apply()
    }

    private companion object {
        const val PREFS = "vod_prefs"
        const val K_SUBTITLE_SIZE = "subtitle_size"
        const val K_SUBTITLE_LOOK = "subtitle_look"
        const val K_SEGMENT = "segment_"
    }
}
