package com.dallas.cabletv.data

import android.content.Context

/** One title in the pick-up lists, with when it was last played here. Zero when that is not known. */
data class PickUpEntry(val item: VodItem, val at: Long)

private fun keyOf(item: VodItem) = "${item.source}:${item.id}"

/** Show key, as the store writes it: source and series id. Null for titles that are not episodes. */
private fun seriesKeyOf(item: VodItem): String? =
    item.seriesId?.takeIf { it.isNotBlank() }?.let { "${item.source}:$it" }

/**
 * Next Up for provider (IPTV) series. For each show whose latest episode was finished, the episode
 * after it, looked up in the show's episode list through [episodesOf]. Shows are taken newest first.
 */
fun nextEpisodesFor(
    progress: List<SeriesProgress>,
    episodesOf: (seriesId: String) -> List<VodItem>,
    limit: Int = 8
): List<PickUpEntry> {
    val out = mutableListOf<PickUpEntry>()
    for (p in progress) {
        if (out.size >= limit) break
        if (p.source != "xtream" || !p.done) continue
        val episodes = episodesOf(p.seriesId)
        val at = episodes.indexOfFirst { it.id == p.episodeId }
        if (at < 0) continue
        val next = episodes.getOrNull(at + 1) ?: continue
        out += PickUpEntry(next, p.at)
    }
    return out
}

/**
 * Continue Watching and Next Up as one list for the Lounge home screen, most recent first. A show's
 * Next Up is left out while one of its episodes is part way through, because that episode is the
 * one to pick up. Titles listed twice appear once.
 */
fun mergePickUp(resume: List<PickUpEntry>, nextUp: List<PickUpEntry>, limit: Int = 12): List<VodItem> {
    val inProgress = resume.mapNotNull { seriesKeyOf(it.item) }.toSet()
    val seen = HashSet<String>()
    val out = mutableListOf<PickUpEntry>()
    for (e in resume) if (seen.add(keyOf(e.item))) out += e
    for (e in nextUp) {
        if (seriesKeyOf(e.item)?.let { it in inProgress } == true) continue
        if (seen.add(keyOf(e.item))) out += e
    }
    // sortedByDescending is stable, so entries with no time keep the order they came in.
    return out.sortedByDescending { it.at }.take(limit).map { it.item }
}

/** When this device last played the show an episode belongs to. Zero when it has not. */
fun seriesTime(progress: List<SeriesProgress>, item: VodItem): Long =
    progress.firstOrNull { it.source == item.source && it.seriesId == item.seriesId }?.at ?: 0L

/** Next Up for Home: Jellyfin's list and the provider's, newest first, each shown once. */
fun orderNextUp(jellyfin: List<VodItem>, provider: List<PickUpEntry>, progress: List<SeriesProgress>): List<VodItem> {
    val entries = jellyfin.map { PickUpEntry(it, seriesTime(progress, it)) } + provider
    val seen = HashSet<String>()
    return entries.sortedByDescending { it.at }.filter { seen.add(keyOf(it.item)) }.map { it.item }
}

/** The Xtream login as a client, or null when no provider is set up. Shared with Home and the Lounge. */
fun providerClient(context: Context): XtreamClient? {
    val settings = SettingsStore(context).load()
    if (!settings.hasXtream) return null
    return XtreamClient(settings.xtreamServer, settings.xtreamUser, settings.xtreamPass)
}

/** Provider Next Up, using a show's episode list cached for a few hours so Home and the Lounge share one fetch. */
object ProviderNextUp {
    private const val TTL_MS = 6 * 3_600_000L
    private val episodeCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<VodItem>>>()

    fun episodes(client: XtreamClient, seriesId: String): List<VodItem> {
        val hit = episodeCache[seriesId]
        if (hit != null && System.currentTimeMillis() - hit.first < TTL_MS) return hit.second
        val list = runCatching { client.seriesEpisodes(seriesId) }.getOrDefault(emptyList())
        if (list.isNotEmpty()) episodeCache[seriesId] = System.currentTimeMillis() to list
        return list
    }

    fun next(context: Context, progress: List<SeriesProgress>): List<PickUpEntry> {
        val client = providerClient(context) ?: return emptyList()
        return nextEpisodesFor(progress, { episodes(client, it) })
    }
}
