package com.dallas.cabletv.data.companion.client

import com.dallas.cabletv.data.Settings
import com.dallas.cabletv.data.companion.CompanionProtocol.Sections
import com.dallas.cabletv.data.companion.server.SyncData
import com.dallas.cabletv.data.companion.server.SyncSource
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/**
 * The id the phone's own sync copy is stored under. No TV is ever given this id, so it never
 * clashes with a paired TV's copy.
 */
const val PHONE_SYNC_ID = "this-phone"

private const val THIS_PHONE = "This phone"

/**
 * Where the other end of a sync goes when [picked] is chosen for one end. [other] stays unless it is
 * the same place. Then the two swap: it takes [previous], what this end had before. When [usable]
 * says that cannot work, it takes the first of [places] that can, and [previous] if none can.
 */
fun otherSyncEnd(picked: String, previous: String?, other: String?, places: List<String>, usable: (String) -> Boolean = { true }): String? {
    if (picked != other) return other
    if (previous != null && previous != picked && usable(previous)) return previous
    return places.firstOrNull { it != picked && usable(it) } ?: previous
}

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

/** Every section of this phone's own setup, as it is now. Logins follow [phoneLogins]. */
fun phoneSections(source: SyncSource): JSONObject =
    SyncData.export(source, THIS_PHONE, Sections.ALL).getJSONObject("sections").put(Sections.LOGINS, phoneLogins(source.settings()))

/**
 * What to remember about [own] when [copied] sections are copied to the phone, so a later change on
 * the phone can be told apart. Sections not copied keep what [old] remembered. The lineup can be
 * large, so only a fingerprint of it is kept.
 */
fun rememberedSections(old: JSONObject?, own: JSONObject, copied: List<String>): JSONObject {
    val out = JSONObject()
    old?.eachKey { out.put(it, old.get(it)) }
    copied.filter { own.has(it) }.forEach { key ->
        val section = own.getJSONObject(key)
        out.put(key, if (key == Sections.LINEUP) JSONObject().put("fingerprint", lineupFingerprint(section)) else section)
    }
    return out
}

/**
 * The parts of [own], the phone's setup now, that take the place of the saved copy's: those that
 * changed since that section was last copied to the phone. [seen] is what [rememberedSections] kept.
 * A section missing from it was never copied, and is compared with an empty setup. So something the
 * phone never had is not sent as blank, but something cleared after a copy is.
 */
fun newerPhoneSections(own: JSONObject, seen: JSONObject?): JSONObject {
    val out = JSONObject()
    fun add(key: String, section: JSONObject) {
        if (section.length() > 0) out.put(key, section)
    }
    val none = JSONObject()
    fun now(key: String) = own.optJSONObject(key) ?: none
    fun before(key: String) = seen?.optJSONObject(key)

    add(Sections.LOGINS, newerLogins(now(Sections.LOGINS), before(Sections.LOGINS)))

    val channels = changedFields(now(Sections.CHANNELS), before(Sections.CHANNELS), listOf("hidden_filters", "strip_prefixes"))
    val hidden = changedProfiles(now(Sections.CHANNELS), before(Sections.CHANNELS), "hidden_filters")
    if (hidden.length() > 0) channels.put("profiles", hidden)
    add(Sections.CHANNELS, channels)

    val favorites = changedProfiles(now(Sections.FAVORITES), before(Sections.FAVORITES), "favorites")
    if (favorites.length() > 0) add(Sections.FAVORITES, JSONObject().put("profiles", favorites))

    add(Sections.LOCK, changedFields(now(Sections.LOCK), before(Sections.LOCK), listOf("pin_record", "locked_filters")))

    // The lineup goes as a whole. A TV refuses an empty one, so it is never sent.
    val lineup = now(Sections.LINEUP)
    val hasRows = (lineup.optJSONArray("lineup")?.length() ?: 0) > 0
    if (hasRows && lineupFingerprint(lineup) != before(Sections.LINEUP)?.optString("fingerprint")) add(Sections.LINEUP, lineup)
    return out
}

/** What copying from this phone sends: its saved copy with the [newer] parts on top. Null when it has neither. */
fun phoneSyncFile(copy: JSONObject?, newer: JSONObject): JSONObject? {
    if (newer.length() == 0) return copy
    val saved = copy?.optJSONObject("sections")
    val sections = JSONObject()
    newer.eachKey { key ->
        val section = newer.getJSONObject(key)
        val base = saved?.optJSONObject(key)
        sections.put(key, if (base == null || key == Sections.LINEUP) section else mergedSection(base, section))
    }
    val fresh = JSONObject().put("source_tv", copy?.optString("source_tv") ?: THIS_PHONE).put("sections", sections)
    return mergedPhoneCopy(copy, fresh)
}

private fun newerLogins(own: JSONObject, seen: JSONObject?): JSONObject {
    val out = JSONObject()
    for (keys in listOf(LIVE_LOGIN_KEYS, JELLYFIN_LOGIN_KEYS)) {
        if (!own.has(keys.first())) continue
        // The app fills in the expiry date by itself, so it does not count as a new login.
        val changed = seen == null || keys.any { it != "subscription_expiry" && own.optString(it) != seen.optString(it) }
        if (changed) keys.forEach { out.put(it, own.get(it)) }
    }
    return out
}

/** A value as text to compare. Missing, null, false, blank and an empty list all count as empty. */
private fun comparable(section: JSONObject?, key: String): String = when (val v = section?.opt(key)) {
    null, JSONObject.NULL, false -> ""
    is JSONArray -> (0 until v.length()).map { v.optString(it) }.sorted().joinToString("\n")
    else -> v.toString().trim()
}

private fun changedFields(own: JSONObject, seen: JSONObject?, keys: List<String>): JSONObject {
    val out = JSONObject()
    keys.forEach { if (comparable(own, it) != comparable(seen, it)) out.put(it, own.get(it)) }
    return out
}

/** The profiles in [own] whose [key] changed since [seen]. */
private fun changedProfiles(own: JSONObject, seen: JSONObject?, key: String): JSONArray {
    val out = JSONArray()
    val before = profilesOf(seen)
    profilesOf(own).forEach { p ->
        val old = before.firstOrNull { sameName(it, p) }
        if (comparable(p, key) != comparable(old, key)) out.put(p)
    }
    return out
}

/** [base] with the fields of [top] on top. Profiles are matched by name, and the ones only in [base] stay. */
private fun mergedSection(base: JSONObject, top: JSONObject): JSONObject {
    val out = JSONObject()
    base.eachKey { out.put(it, base.get(it)) }
    top.eachKey { out.put(it, top.get(it)) }
    if (base.has("profiles") && top.has("profiles")) {
        val changed = profilesOf(top)
        val kept = profilesOf(base).filter { p -> changed.none { sameName(it, p) } }
        out.put("profiles", JSONArray().also { a -> (changed + kept).forEach { a.put(it) } })
    }
    return out
}

private fun profilesOf(section: JSONObject?): List<JSONObject> {
    val list = section?.optJSONArray("profiles") ?: return emptyList()
    return (0 until list.length()).mapNotNull { list.optJSONObject(it) }
}

private fun sameName(a: JSONObject, b: JSONObject): Boolean =
    a.optString("name").trim().equals(b.optString("name").trim(), ignoreCase = true)

private fun lineupFingerprint(section: JSONObject): String =
    MessageDigest.getInstance("SHA-256").digest(section.toString().toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

private inline fun JSONObject.eachKey(block: (String) -> Unit) = keys().asSequence().toList().forEach(block)

private fun syncFile(from: JSONObject, sections: JSONObject): JSONObject =
    JSONObject()
        .put("format", from.optInt("format", 1))
        .put("source_tv", from.optString("source_tv"))
        .put("sections", sections)
