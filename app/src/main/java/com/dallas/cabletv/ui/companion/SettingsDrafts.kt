package com.dallas.cabletv.ui.companion

import androidx.compose.runtime.mutableStateMapOf

/**
 * What the person typed in a TV's settings and has not saved, by field. Each field shows its draft, or
 * the TV's value when there is none, so typing survives a reload from the TV, another page and another
 * tab. Drafts can hold passwords, so they live in memory only. A field's name starts with its section,
 * such as "live.server".
 */
class SettingsDrafts {
    private val typed = mutableStateMapOf<String, String>()

    /** The text to show in [field], where [saved] is what the TV has. */
    fun text(field: String, saved: String = ""): String = typed[field] ?: saved

    fun type(field: String, text: String) {
        typed[field] = text
    }

    /** The drafts of [fields] as they are now. */
    fun typed(vararg fields: String): Map<String, String> = typed.filterKeys { it in fields }

    /** Every draft in [section] as it is now. */
    fun typedIn(section: String): Map<String, String> = typed.filterKeys { it.startsWith("$section.") }

    /** Drops the drafts the TV has now saved. A field that was changed again since [sent] keeps its newer text. */
    fun saved(sent: Map<String, String>) {
        sent.forEach { (field, text) -> if (typed[field] == text) typed.remove(field) }
    }

    companion object {
        const val LINEUP_CSV = "lineup.csv"
        const val LINEUP_KEY = "lineup.key"
        const val LINEUP_MODEL = "lineup.model"
    }
}
