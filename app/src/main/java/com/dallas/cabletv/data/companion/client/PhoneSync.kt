package com.dallas.cabletv.data.companion.client

import com.dallas.cabletv.data.Settings
import com.dallas.cabletv.data.companion.CompanionProtocol.Sections
import com.dallas.cabletv.data.companion.server.SyncData
import org.json.JSONObject

/**
 * The id the phone's own sync copy is stored under. No TV is ever given this id, so it never
 * clashes with a paired TV's copy.
 */
const val PHONE_SYNC_ID = "this-phone"

/** The section keys present in a sync file, in the order the file holds them. */
fun syncSectionKeys(data: JSONObject): List<String> =
    data.optJSONObject("sections")?.keys()?.asSequence()?.toList().orEmpty()

/** A sync file holding only the sections in [keys] that [data] has. */
fun syncFileWithSections(data: JSONObject, keys: List<String>): JSONObject {
    val all = data.optJSONObject("sections") ?: JSONObject()
    val picked = JSONObject()
    keys.forEach { key -> if (all.has(key)) picked.put(key, all.get(key)) }
    return syncFile(data, picked)
}

/**
 * The phone's copy after [fresh] has been exported from a TV. Sections in [fresh] replace the same
 * sections in [old]; sections [fresh] does not have keep their older values.
 */
fun mergedPhoneCopy(old: JSONObject?, fresh: JSONObject): JSONObject {
    val sections = JSONObject()
    old?.optJSONObject("sections")?.let { s -> s.keys().asSequence().forEach { sections.put(it, s.get(it)) } }
    fresh.optJSONObject("sections")?.let { s -> s.keys().asSequence().forEach { sections.put(it, s.get(it)) } }
    return syncFile(fresh, sections)
}

private val LIVE_LOGIN_KEYS =
    listOf("xtream_server", "xtream_user", "xtream_pass", "m3u_url", "epg_url", "stalker_url", "stalker_mac", "subscription_expiry")
private val JELLYFIN_LOGIN_KEYS = listOf("jellyfin_server", "jellyfin_token", "jellyfin_user_id")

/**
 * The logins this phone itself watches with, as a logins section. Live TV and Jellyfin are each left
 * out when the phone has none, so an empty phone never clears a TV's login. When live TV is there, all
 * its fields are, blank ones too, so an old provider of another kind is cleared on the TV.
 */
fun phoneLogins(s: Settings): JSONObject {
    val all = SyncData.loginsJson(s)
    val out = JSONObject()
    if (s.hasLiveSource) LIVE_LOGIN_KEYS.forEach { out.put(it, all.get(it)) }
    if (s.hasJellyfin) JELLYFIN_LOGIN_KEYS.forEach { out.put(it, all.get(it)) }
    return out
}

/**
 * The parts of [own], the phone's logins now, that are newer than the saved copy. [seen] is what the
 * phone's logins were when logins were last copied to it. Null means they never were, or that the
 * copy is from before this was kept, and then the phone's own logins are used.
 */
fun newerPhoneLogins(own: JSONObject, seen: JSONObject?): JSONObject {
    val out = JSONObject()
    for (keys in listOf(LIVE_LOGIN_KEYS, JELLYFIN_LOGIN_KEYS)) {
        if (!own.has(keys.first())) continue
        // The app fills in the expiry date by itself, so it does not count as a new login.
        val changed = seen == null || keys.any { it != "subscription_expiry" && own.optString(it) != seen.optString(it) }
        if (changed) keys.forEach { out.put(it, own.get(it)) }
    }
    return out
}

/** What copying from this phone sends: its saved copy with [newer] logins on top. Null when it has neither. */
fun phoneSyncFile(copy: JSONObject?, newer: JSONObject): JSONObject? {
    if (newer.length() == 0) return copy
    val logins = JSONObject()
    copy?.optJSONObject("sections")?.optJSONObject(Sections.LOGINS)?.let { l -> l.keys().asSequence().forEach { logins.put(it, l.get(it)) } }
    newer.keys().asSequence().forEach { logins.put(it, newer.get(it)) }
    val fresh = JSONObject()
        .put("source_tv", copy?.optString("source_tv") ?: "This phone")
        .put("sections", JSONObject().put(Sections.LOGINS, logins))
    return mergedPhoneCopy(copy, fresh)
}

private fun syncFile(from: JSONObject, sections: JSONObject): JSONObject =
    JSONObject()
        .put("format", from.optInt("format", 1))
        .put("source_tv", from.optString("source_tv"))
        .put("sections", sections)
