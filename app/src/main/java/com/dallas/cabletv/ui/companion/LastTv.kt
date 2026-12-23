package com.dallas.cabletv.ui.companion

import android.content.Context

/** Remembers the TV that was opened last, so the app can start on it. */
class LastTv(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("cabletv_companion_last", Context.MODE_PRIVATE)

    var id: String?
        get() = prefs.getString(KEY, null)
        set(value) = prefs.edit().putString(KEY, value).apply()

    private companion object {
        const val KEY = "tv"
    }
}

/**
 * The TV to open straight away, or null for My TVs. Only a fresh start of the app opens one, so Back
 * stays on My TVs, and a TV that is no longer paired is not opened.
 */
fun tvToOpen(freshStart: Boolean, lastId: String?, pairedIds: List<String>): String? =
    lastId?.takeIf { freshStart && it in pairedIds }
