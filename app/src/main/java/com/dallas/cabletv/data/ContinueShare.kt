package com.dallas.cabletv.data

import android.content.Context
import android.net.Uri
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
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
 *
 * The provider never builds this list. Cable TV writes it to `shared_continue.json` when its shelves load
 * ([invalidate]), fetching the pictures at the same time, and the provider only reads the file.
 * Image addresses carry the Jellyfin login, so Lounge never gets them: it asks for
 * content://.../image/<kind>/<id> and the provider serves the file that was fetched at write time.
 */
object ContinueShare {
    private const val FILE = "shared_continue.json"
    private const val IMAGE_DIR = "lounge_images"
    private const val IMAGE_TTL_MS = 24 * 3_600_000L
    private val ID = Regex("[A-Za-z0-9-]{1,64}")
    private val KINDS = setOf("backdrop", "poster")
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "continue-share").apply { isDaemon = true } }
    private val queued = AtomicBoolean(false)

    fun uri(context: Context): Uri = Uri.parse("content://${context.packageName}.favorites/continue")

    fun imageUri(context: Context, kind: String, id: String): Uri =
        Uri.parse("content://${context.packageName}.favorites/image/$kind/$id")

    /**
     * Rebuilds the snapshot in the background after Cable TV reloads its shelves, then tells Lounge if it changed.
     * Calls that arrive while one is already waiting to run are folded into it. Safe to call from any thread.
     */
    fun invalidate(context: Context) {
        val app = context.applicationContext
        if (!queued.compareAndSet(false, true)) return
        io.execute {
            queued.set(false)
            runCatching { refresh(app) }
        }
    }

    /** Builds the list (this may use the network, so never from the provider), saves it and fetches its pictures. */
    private fun refresh(context: Context) {
        // A failure keeps the previous snapshot, so a bad moment never blanks Lounge.
        val items = runCatching { buildPickUp(context) }.getOrNull() ?: return
        val rows = rows(items).zip(items).map { (row, item) ->
            row.copy(imageKind = fetchImage(context, row.imageKind, item) ?: row.imageKind)
        }
        pruneImages(context, rows)
        save(context, rows)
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

    fun toJson(rows: List<ContinueRow>): String = JSONArray().apply {
        rows.forEach { r ->
            put(JSONObject().apply {
                put("id", r.id)
                put("title", r.title)
                put("subtitle", r.subtitle)
                put("progress", r.progress.toDouble())
                r.minutesLeft?.let { put("minutesLeft", it) }
                put("imageKind", r.imageKind)
            })
        }
    }.toString()

    fun fromJson(text: String?): List<ContinueRow> {
        if (text.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(text)
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id").takeIf { ID.matches(it) } ?: return@mapNotNull null
                ContinueRow(
                    id = id,
                    title = o.optString("title"),
                    subtitle = o.optString("subtitle"),
                    progress = o.optDouble("progress", 0.0).toFloat().coerceIn(0f, 1f),
                    minutesLeft = if (o.has("minutesLeft")) o.optInt("minutesLeft") else null,
                    imageKind = o.optString("imageKind").takeIf { it in KINDS } ?: "poster",
                )
            }
        }.getOrDefault(emptyList())
    }

    /** What the provider serves. Reads the snapshot file only. */
    fun load(context: Context): List<ContinueRow> =
        fromJson(runCatching { File(context.filesDir, FILE).readText() }.getOrNull())

    /** Saves [rows] and tells Lounge, unless nothing changed. Call off the main thread. */
    private fun save(context: Context, rows: List<ContinueRow>) {
        val file = File(context.filesDir, FILE)
        val text = toJson(rows)
        if (file.exists() && runCatching { file.readText() }.getOrNull() == text) return
        val temp = File(context.filesDir, "$FILE.tmp")
        temp.writeText(text)
        if (!temp.renameTo(file)) {
            file.writeText(text)
            temp.delete()
        }
        context.contentResolver.notifyChange(uri(context), null)
    }

    private fun imageDir(context: Context) = File(context.cacheDir, IMAGE_DIR)

    /**
     * Fetches the picture for [item] with Cable TV's login, kept for a day. Returns the kind that is now on disk
     * (the backdrop falls back to the poster), or null when nothing could be fetched.
     */
    private fun fetchImage(context: Context, kind: String, item: VodItem): String? {
        val candidates = buildList {
            if (kind == "backdrop" && item.backdropUrl != null) add("backdrop" to item.backdropUrl)
            add("poster" to item.posterUrl)
        }
        val dir = imageDir(context).apply { mkdirs() }
        for ((k, url) in candidates) {
            val file = File(dir, "${k}_${item.id}.jpg")
            if (file.exists() && System.currentTimeMillis() - file.lastModified() < IMAGE_TTL_MS) return k
            val ok = runCatching {
                http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@use false
                    val bytes = resp.body?.bytes() ?: return@use false
                    val temp = File(dir, "${file.name}.tmp")
                    temp.writeBytes(bytes)
                    if (!temp.renameTo(file)) { file.writeBytes(bytes); temp.delete() }
                    true
                }
            }.getOrDefault(false)
            if (ok) return k
            if (file.exists()) return k
        }
        return null
    }

    /** Removes pictures of titles that left the list. */
    private fun pruneImages(context: Context, rows: List<ContinueRow>) {
        val keep = rows.flatMap { listOf("backdrop_${it.id}.jpg", "poster_${it.id}.jpg") }.toSet()
        imageDir(context).listFiles()?.forEach { if (it.name !in keep) it.delete() }
    }

    /**
     * The picture for a title in the snapshot, already fetched. Only snapshot ids are served and nothing is
     * fetched here, so this can't be used to reach anything else.
     */
    fun imageFile(context: Context, kind: String, id: String): File? {
        if (!ID.matches(id) || kind !in KINDS) return null
        if (load(context).none { it.id == id }) return null
        return File(imageDir(context), "${kind}_$id.jpg").takeIf { it.isFile }
    }
}
