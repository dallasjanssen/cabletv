package com.dallas.cabletv.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Server address with a scheme and no trailing slash. A bare host or host:port gets http://. */
internal fun normalizeJellyfinServer(server: String): String {
    val t = server.trim().trimEnd('/')
    if (t.isEmpty()) return t
    return if (t.contains("://")) t else "http://$t"
}

/**
 * Jellyfin client: sign in, browse and search the library, build playback URLs, and
 * report playback progress so the server keeps watched status and resume points in step.
 * Playback sends the file as it is when the device can play it, and has the server convert it when not.
 */
class JellyfinClient(server: String, private val token: String, private val userId: String) {

    private val base = normalizeJellyfinServer(server)
    private val http = newHttp()

    companion object {
        private fun newHttp(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()

        private const val EXPIRED = "Jellyfin sign-in has expired. Sign in again in Settings."

        /** Returns Pair(accessToken, userId). */
        fun login(server: String, username: String, password: String): Pair<String, String> {
            val body = JSONObject()
                .put("Username", username)
                .put("Pw", password)
                .toString()
                .toRequestBody("application/json".toMediaType())

            val req = Request.Builder()
                .url("${normalizeJellyfinServer(server)}/Users/AuthenticateByName")
                .header("Authorization", JellyfinDevice.auth)
                .post(body)
                .build()

            newHttp().newCall(req).execute().use { resp ->
                if (resp.code == 401) error("Wrong username or password.")
                if (!resp.isSuccessful) error("Jellyfin login failed (HTTP ${resp.code})")
                val json = JSONObject(resp.body!!.string())
                return json.getString("AccessToken") to json.getJSONObject("User").getString("Id")
            }
        }
    }

    private fun authHeader(): String = "${JellyfinDevice.auth}, Token=\"$token\""

    private fun getJson(path: String): JSONObject {
        val req = Request.Builder()
            .url("$base$path")
            .header("Authorization", authHeader())
            .build()
        http.newCall(req).execute().use { resp ->
            if (resp.code == 401) error(EXPIRED)
            if (!resp.isSuccessful) error("Jellyfin returned HTTP ${resp.code}")
            return JSONObject(resp.body!!.string())
        }
    }

    private fun postJson(path: String, body: JSONObject) {
        post(path, body) { }
    }

    private fun <T> post(path: String, body: JSONObject, read: (String) -> T): T {
        val req = Request.Builder()
            .url("$base$path")
            .header("Authorization", authHeader())
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(req).execute().use { resp ->
            if (resp.code == 401) error(EXPIRED)
            if (!resp.isSuccessful) error("Jellyfin returned HTTP ${resp.code}")
            return read(resp.body?.string().orEmpty())
        }
    }

    private fun mapItems(arr: JSONArray): List<VodItem> =
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val id = o.getString("Id")
            val type = o.str("Type") ?: ""
            val userData = o.optJSONObject("UserData")
            // Episodes use their show's backdrop. Movies and shows use their own.
            val backdropId = when {
                (o.optJSONArray("BackdropImageTags")?.length() ?: 0) > 0 -> id
                o.str("ParentBackdropItemId") != null -> o.str("ParentBackdropItemId")
                else -> null
            }
            VodItem(
                id = id,
                name = cleanDisplayName(o.str("Name") ?: ""),
                year = o.optInt("ProductionYear", 0).takeIf { it > 0 },
                overview = o.str("Overview"),
                posterUrl = "$base/Items/$id/Images/Primary?maxHeight=480&api_key=$token",
                streamUrl = "$base/Videos/$id/stream?static=true&api_key=$token",
                type = type,
                played = userData?.optBoolean("Played") ?: false,
                backdropUrl = backdropId?.let { "$base/Items/$it/Images/Backdrop?maxWidth=1280&api_key=$token" },
                season = if (type == "Episode") o.optInt("ParentIndexNumber", 0).takeIf { it > 0 } else null,
                episode = if (type == "Episode") o.optInt("IndexNumber", 0).takeIf { it > 0 } else null,
                seriesName = o.str("SeriesName")?.let(::cleanDisplayName),
                runtimeMinutes = (o.optLong("RunTimeTicks", 0L) / 600_000_000L).toInt().takeIf { it > 0 },
                progress = userData?.optDouble("PlayedPercentage", 0.0)?.takeIf { it > 0.0 }?.let { (it / 100.0).toFloat() },
                // Jellyfin counts in ticks of 100 nanoseconds; 10,000 ticks make a millisecond.
                positionMs = (userData?.optLong("PlaybackPositionTicks", 0L) ?: 0L) / 10_000L,
                category = o.optJSONArray("Genres")?.let { g ->
                    if (g.length() == 0 || g.isNull(0)) null else g.optString(0).takeIf { it.isNotBlank() && it != "null" }
                }.orEmpty(),
                seriesId = if (type == "Episode") o.str("SeriesId") else null
            )
        }

    fun recentlyAdded(limit: Int = 60): List<VodItem> =
        mapItems(
            getJson(
                "/Users/$userId/Items?IncludeItemTypes=Movie,Series&Recursive=true" +
                    "&SortBy=DateCreated&SortOrder=Descending&Limit=$limit&Fields=Overview,Genres"
            ).getJSONArray("Items")
        )

    /** One title by its id, with the fields the details page needs. */
    fun item(id: String): VodItem? =
        mapItems(JSONArray().put(getJson("/Users/$userId/Items/$id?Fields=Overview,Genres"))).firstOrNull()

    fun continueWatching(limit: Int = 20): List<VodItem> =
        mapItems(
            getJson("/Users/$userId/Items/Resume?Limit=$limit&MediaTypes=Video&Fields=Overview,Genres")
                .getJSONArray("Items")
        )

    /** Movies and series whose names match the search text. */
    fun search(term: String, limit: Int = 40): List<VodItem> {
        val encoded = java.net.URLEncoder.encode(term, "UTF-8")
        return mapItems(
            getJson(
                "/Users/$userId/Items?searchTerm=$encoded&IncludeItemTypes=Movie,Series" +
                    "&Recursive=true&Limit=$limit&Fields=Overview,Genres"
            ).getJSONArray("Items")
        )
    }

    /** A browsable slice of the library, grouped later by [VodItem.category]. Pages through up to [limit] items. */
    fun browse(type: String, limit: Int = 5000): List<VodItem> {
        val pageSize = 300
        val out = mutableListOf<VodItem>()
        while (out.size < limit) {
            val want = minOf(pageSize, limit - out.size)
            val json = getJson(
                "/Users/$userId/Items?IncludeItemTypes=$type&Recursive=true" +
                    "&SortBy=SortName&SortOrder=Ascending&StartIndex=${out.size}&Limit=$want&Fields=Overview,Genres"
            )
            val items = json.optJSONArray("Items") ?: break
            if (items.length() == 0) break
            out += mapItems(items)
            val total = json.optInt("TotalRecordCount", -1)
            if (items.length() < want || (total >= 0 && out.size >= total)) break
        }
        return out
    }

    fun episodes(seriesId: String): List<VodItem> =
        mapItems(
            getJson("/Shows/$seriesId/Episodes?UserId=$userId&Fields=Overview").getJSONArray("Items")
        )

    fun castStreams(itemId: String): CastStreams =
        parseCastStreams(getJson("/Users/$userId/Items/$itemId?Fields=MediaSources"), itemId)

    fun castUrl(itemId: String, mediaSourceId: String, playSession: String, audioIndex: Int?, burnSubtitle: Int?): String =
        jellyfinCastUrl(base, itemId, mediaSourceId, token, playSession, audioIndex, burnSubtitle)

    /** A text subtitle as WebVTT, which the receiver reads by itself. */
    fun subtitleUrl(itemId: String, mediaSourceId: String, index: Int): String =
        "$base/Videos/$itemId/$mediaSourceId/Subtitles/$index/0/Stream.vtt?api_key=$token"

    /** Ends the server's conversion for a cast that stopped. */
    fun stopCastEncoding(playSession: String) = stopEncoding(JELLYFIN_CAST_DEVICE, playSession)

    /** Ends the server's conversion for a title this device was playing. */
    fun stopEncoding(playSession: String) = stopEncoding(JellyfinDevice.id, playSession)

    private fun stopEncoding(device: String, playSession: String) {
        val req = Request.Builder()
            .url("$base/Videos/ActiveEncodings?deviceId=$device&playSessionId=$playSession")
            .header("Authorization", authHeader())
            .delete()
            .build()
        http.newCall(req).execute().close()
    }

    /**
     * Asks the server how to play a title on a device with this [support]. The saved [audioLanguage]
     * and [captions] choices are followed when the server has to convert, because then only the
     * tracks asked for are in the stream. Throws when the server cannot answer.
     */
    fun planTitle(
        item: VodItem,
        support: DeviceSupport,
        request: TitleRequest,
        audioLanguage: String?,
        captions: String?
    ): TitlePlan {
        val profile = deviceProfile(support)
        fun ask(audio: Int?, draw: Int?): TitlePlan? = parseTitlePlan(
            post("/Items/${item.id}/PlaybackInfo", playbackInfoBody(userId, item.id, profile, audio, draw, request.convert)) { JSONObject(it) },
            base, item.id, item.streamUrl, support.audio, draw
        )

        var audio = request.audio
        var plan = ask(audio, null) ?: error("Jellyfin has no file for this title.")
        if (audio == null) {
            audio = audioToAskFor(plan, audioLanguage)
            if (audio != null) plan = ask(audio, null) ?: plan
        }
        val caption = when {
            request.captionPicked -> plan.subtitles.firstOrNull { it.index == request.caption }
            plan.converting -> captionToBring(plan, captions)
            else -> null
        } ?: return plan
        if (!caption.isText) return ask(audio, caption.index) ?: plan
        return if (plan.converting) plan.copy(fetchedSubtitle = caption.index) else plan
    }

    /** The named points in a title. Empty when it has none. */
    fun chapters(itemId: String): List<Chapter> =
        parseChapters(getJson("/Users/$userId/Items/$itemId?Fields=Chapters"))

    /** Tells the server playback started. Positions are in milliseconds, converted to Jellyfin ticks. */
    fun reportStart(itemId: String, positionMs: Long, plan: TitlePlan? = null) =
        report("/Sessions/Playing", itemId, positionMs, false, plan)

    /** Tells the server where playback is. Called every few seconds while watching. */
    fun reportProgress(itemId: String, positionMs: Long, paused: Boolean, plan: TitlePlan? = null) =
        report("/Sessions/Playing/Progress", itemId, positionMs, paused, plan)

    /**
     * Tells the server playback stopped. The server uses the last position to set watched status,
     * and ends the conversion when [plan] had one.
     */
    fun reportStopped(itemId: String, positionMs: Long, plan: TitlePlan? = null) =
        report("/Sessions/Playing/Stopped", itemId, positionMs, false, plan)

    /**
     * Next Up: the next unwatched episode of each show, most recently watched first. Shows last
     * watched before [cutoffDays] ago are left out. Zero means no limit. Episodes that are part
     * way through are left out, since Continue Watching already has them.
     */
    fun nextUp(limit: Int = 12, cutoffDays: Int = 30): List<VodItem> {
        val cutoff = nextUpCutoff(cutoffDays)?.let { "&NextUpDateCutoff=" + java.net.URLEncoder.encode(it, "UTF-8") }.orEmpty()
        val items = getJson(
            "/Shows/NextUp?UserId=$userId&Limit=$limit&EnableResumable=false&EnableRewatching=false" +
                "&Fields=Overview,Genres$cutoff"
        ).optJSONArray("Items") ?: JSONArray()
        return mapItems(items)
    }

    /** The seek thumbnails for one title, or null when trickplay has not been made for it. */
    fun trickplay(itemId: String): TrickplayInfo? =
        parseTrickplay(getJson("/Users/$userId/Items/$itemId?Fields=Trickplay"), itemId)

    /** One tile image of the seek thumbnails as JPEG bytes. Null when the server does not have it. */
    fun trickplayTile(itemId: String, width: Int, tile: Int): ByteArray? {
        val req = Request.Builder()
            .url("$base/Videos/$itemId/Trickplay/$width/$tile.jpg?mediaSourceId=$itemId")
            .header("Authorization", authHeader())
            .build()
        http.newCall(req).execute().use { resp ->
            if (resp.code == 404) return null
            if (resp.code == 401) error(EXPIRED)
            if (!resp.isSuccessful) error("Jellyfin returned HTTP ${resp.code}")
            return resp.body?.bytes()
        }
    }

    /** The parts of one title that can be skipped. Empty when the server has none, or is older than 10.10. */
    fun segments(itemId: String): List<PlaybackSegment> =
        parseSegments(getJson("/MediaSegments/$itemId?" + SegmentKind.entries.joinToString("&") { "includeSegmentTypes=${it.name}" }))

    /** Marks a title watched or unwatched for this user, as the Jellyfin apps do. Unwatched also clears its place. */
    fun setPlayed(itemId: String, played: Boolean) {
        val url = "$base/UserPlayedItems/$itemId?userId=$userId"
        val req = Request.Builder().url(url).header("Authorization", authHeader())
        val built = if (played) req.post("".toRequestBody()).build() else req.delete().build()
        http.newCall(built).execute().use { resp ->
            if (resp.code == 401) error(EXPIRED)
            if (!resp.isSuccessful) error("Jellyfin returned HTTP ${resp.code}")
        }
    }

    private fun report(path: String, itemId: String, positionMs: Long, paused: Boolean, plan: TitlePlan?) {
        val body = JSONObject()
            .put("ItemId", itemId)
            .put("MediaSourceId", plan?.mediaSourceId ?: itemId)
            .put("PositionTicks", positionMs * 10_000L)
            .put("IsPaused", paused)
            .put("CanSeek", true)
            .put("PlayMethod", if (plan == null) "DirectStream" else if (plan.converting) "Transcode" else "DirectPlay")
        plan?.playSession?.let { body.put("PlaySessionId", it) }
        postJson(path, body)
    }
}
