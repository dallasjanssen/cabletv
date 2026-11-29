package com.dallas.cabletv.data

import android.content.Context
import android.net.Uri
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/** The active profile's Jellyfin login as a client, or null when it isn't signed in. */
fun activeJellyfin(context: Context): JellyfinClient? {
    val store = SettingsStore(context)
    val settings = store.load()
    val profile = ProfileStore(context).active()
    val (token, userId) = store.profileJellyfin(profile) ?: (settings.jellyfinToken to settings.jellyfinUserId)
    if (settings.jellyfinServer.isBlank() || token.isBlank() || userId.isBlank()) return null
    return JellyfinClient(settings.jellyfinServer, token, userId)
}

/** What the Lounge home screen shows for one Continue Watching title. */
data class ContinueRow(
    val id: String,
    val title: String,
    val subtitle: String,
    val progress: Float,
    val minutesLeft: Int?,
    val imageKind: String,
)

/**
 * Pick-up list for the Lounge home screen, served by [FavoritesProvider]: Continue Watching and Next Up
 * from Jellyfin and from the IPTV provider, merged most recent first.
 * Image addresses carry the Jellyfin login, so Lounge never gets them: it asks for
 * content://…/image/<kind>/<id> and Cable TV fetches and caches the picture itself.
 */
object ContinueShare {
    private const val TTL_MS = 60_000L
    private val ID = Regex("[A-Za-z0-9-]{1,64}")
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private var cached: List<VodItem> = emptyList()
    private var cachedAt = 0L

    fun uri(context: Context): Uri = Uri.parse("content://${context.packageName}.favorites/continue")

    fun imageUri(context: Context, kind: String, id: String): Uri =
        Uri.parse("content://${context.packageName}.favorites/image/$kind/$id")

    /** The pick-up list, at most a minute old. Sources that are not set up or cannot be reached are left out. */
    @Synchronized
    fun items(context: Context): List<VodItem> {
        val now = System.currentTimeMillis()
        if (now - cachedAt < TTL_MS) return cached
        cached = runCatching { buildPickUp(context) }.getOrDefault(emptyList())
        cachedAt = now
        return cached
    }

    private fun buildPickUp(context: Context): List<VodItem> {
        val store = UserStateStore(context, ProfileStore(context).active())
        val jellyfin = activeJellyfin(context)
        val days = SettingsStore(context).load().jellyfinNextUpDays
        val progress = store.seriesProgress()
        // This device's own resume points, from any source, plus Jellyfin's list for titles watched elsewhere.
        val resume = store.continueWatching().map { (item, _) -> PickUpEntry(item, store.playedAt(item)) } +
            runCatching { jellyfin?.continueWatching(12) }.getOrNull().orEmpty()
                .map { PickUpEntry(it, store.playedAt(it)) }
        val jellyfinNext = runCatching { jellyfin?.nextUp(12, days) }.getOrNull().orEmpty()
            .map { PickUpEntry(it, seriesTime(progress, it)) }
        return mergePickUp(resume, jellyfinNext + ProviderNextUp.next(context, progress))
    }

    /** Drops the cached list and tells Lounge, after Cable TV reloads its own shelves. */
    fun invalidate(context: Context) {
        synchronized(this) { cachedAt = 0L }
        context.contentResolver.notifyChange(uri(context), null)
    }

    fun rows(items: List<VodItem>): List<ContinueRow> = items.map { item ->
        val episode = item.type == "Episode"
        val subtitle = when {
            episode -> listOfNotNull(
                item.season?.let { "S$it" },
                item.episode?.let { "E$it" },
                item.name.takeIf { it.isNotBlank() },
            ).joinToString("  ·  ")
            else -> item.year?.toString().orEmpty()
        }
        val progress = (item.progress ?: 0f).coerceIn(0f, 1f)
        ContinueRow(
            id = item.id,
            title = if (episode) item.seriesName ?: item.name else item.name,
            subtitle = subtitle,
            progress = progress,
            minutesLeft = item.runtimeMinutes?.let { (it * (1f - progress)).toInt().coerceAtLeast(1) },
            imageKind = if (item.backdropUrl != null) "backdrop" else "poster",
        )
    }

    /**
     * The picture for a title in the current list, fetched with Cable TV's login and kept for a day.
     * Only titles in the list are served, so this can't be used to fetch anything else.
     */
    fun imageFile(context: Context, kind: String, id: String): File? {
        if (!ID.matches(id) || kind !in setOf("backdrop", "poster")) return null
        val item = items(context).firstOrNull { it.id == id } ?: return null
        val url = (if (kind == "backdrop") item.backdropUrl else null) ?: item.posterUrl
        val dir = File(context.cacheDir, "lounge_images").apply { mkdirs() }
        val file = File(dir, "${kind}_$id.jpg")
        if (file.exists() && System.currentTimeMillis() - file.lastModified() < 24 * 3_600_000L) return file
        return runCatching {
            http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val bytes = resp.body?.bytes() ?: return null
                val temp = File(dir, "${file.name}.tmp")
                temp.writeBytes(bytes)
                if (!temp.renameTo(file)) { file.writeBytes(bytes); temp.delete() }
                file
            }
        }.getOrNull()
    }
}
