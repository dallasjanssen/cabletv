package com.dallas.cabletv.data

import android.content.Context

/**
 * The category picked in the guide or the channel list (Favorites, All channels, or a group). Kept in
 * ordinary preferences so it is still chosen after the app restarts. Nothing here is secret.
 */
object ChannelGroupStore {
    private const val PREFS = "guide_group"
    private const val KEY = "group"

    /** The saved category, or [default] when none was saved or the preferences cannot be read. */
    fun load(context: Context, default: String): String = try {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null)
            ?.takeIf { it.isNotBlank() }
            ?: default
    } catch (e: RuntimeException) {
        default
    }

    /** Saves the category. A failed write is ignored: the choice then lasts only until the app closes. */
    fun save(context: Context, group: String) {
        try {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, group).apply()
        } catch (e: RuntimeException) {
            // Keep the choice for this session only.
        }
    }
}
