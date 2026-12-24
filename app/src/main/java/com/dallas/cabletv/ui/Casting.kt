package com.dallas.cabletv.ui

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.dallas.cabletv.data.DebugLog
import com.dallas.cabletv.data.castContentType
import com.dallas.cabletv.data.castTitleType
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaQueueItem
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.MediaTrack
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.SessionProvider
import com.google.android.gms.cast.framework.media.CastMediaOptions
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.images.WebImage
import org.json.JSONObject

/** Read by Google's Cast library, which is named in the manifest. Uses Google's standard receiver. */
class CastOptionsProvider : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions =
        CastOptions.Builder()
            .setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
            // The app's own screen is the remote, so there is no Cast notification or media session.
            .setCastMediaOptions(
                CastMediaOptions.Builder().setNotificationOptions(null).setMediaSessionEnabled(false).build()
            )
            .build()

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}

/** A TV the phone can cast to. */
data class CastTv(val id: String, val name: String)

/** A subtitle file the TV can switch on. */
data class CastSubtitle(val id: Long, val url: String, val name: String)

/**
 * A movie or episode to put on the TV. [key] says which title it is, and [session] is the name the
 * server's conversion for it goes by. [active] is the subtitle that starts switched on.
 */
data class CastTitle(
    val key: String,
    val session: String,
    val url: String,
    val title: String,
    val subtitle: String?,
    val art: String?,
    val subtitles: List<CastSubtitle> = emptyList(),
    val active: Long? = null
)

/** Where a movie or episode is on the TV. */
data class CastProgress(val positionMs: Long, val durationMs: Long, val playing: Boolean, val buffering: Boolean)

/**
 * Casting from the phone to a Chromecast. The TV fetches the stream itself, so the phone
 * only says what to play. Call everything on the main thread.
 */
class CastController private constructor(context: Context, private val cast: CastContext) {
    /** The TVs found on the network. */
    var tvs by mutableStateOf<List<CastTv>>(emptyList())
        private set
    /** The TV being cast to, or null when the picture is on the phone. */
    var deviceName by mutableStateOf<String?>(null)
        private set
    /** Why the TV is not showing the channel, or null. */
    var error by mutableStateOf<String?>(null)
        private set

    private val router = MediaRouter.getInstance(context)
    private val selector = MediaRouteSelector.Builder()
        .addControlCategory(
            CastMediaControlIntent.categoryForCast(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
        )
        .build()
    private var session: CastSession? = null
    private var client: RemoteMediaClient? = null
    /** The movie or episode the TV is on. It moves by itself when the TV goes on to a queued episode. */
    var titleKey by mutableStateOf<String?>(null)
        private set
    /** The title that played to its end with nothing queued after it. */
    var finishedKey by mutableStateOf<String?>(null)
        private set
    /** The server's name for the conversion of the title on the TV. */
    var titleSession: String? = null
        private set
    private var queued = mutableListOf<String>()
    private var loaded: String? = null
    // What is on the TV is a movie or episode, so leaving live TV must not stop it.
    private var isTitle = false
    private var started = false
    // A title was already on the TV when the app came back, so the first live channel does not replace it.
    private var holdLive = false
    // Counts loads, so the answer to one that a newer channel replaced is ignored.
    private var load = 0

    private val routes = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
    }

    private val status = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() {
            val remote = client ?: return
            if (remote.playerState == MediaStatus.PLAYER_STATE_PLAYING && loaded != null) {
                started = true
                error = null
            }
            if (isTitle) follow(remote)
            if (remote.playerState == MediaStatus.PLAYER_STATE_IDLE && remote.idleReason == MediaStatus.IDLE_REASON_ERROR) {
                DebugLog.log("cast", "The TV reported a playback error")
                failed()
            }
        }
    }

    // Notes which title the TV is on, and when the last of them has ended.
    private fun follow(remote: RemoteMediaClient) {
        val data = remote.mediaInfo?.customData
        val key = data?.optString("key")?.ifBlank { null }
        if (key != null && remote.playerState != MediaStatus.PLAYER_STATE_IDLE) {
            titleKey = key
            titleSession = data.optString("session").ifBlank { null }
        }
        if (remote.playerState == MediaStatus.PLAYER_STATE_IDLE &&
            remote.idleReason == MediaStatus.IDLE_REASON_FINISHED &&
            (remote.mediaStatus?.loadingItemId ?: MediaQueueItem.INVALID_ITEM_ID) == MediaQueueItem.INVALID_ITEM_ID &&
            titleKey != null && titleKey == queued.lastOrNull()
        ) {
            started = false
            finishedKey = titleKey
        }
    }

    private val sessions = object : SessionManagerListener<CastSession> {
        override fun onSessionStarted(session: CastSession, sessionId: String) = attach(session)
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) {
            // A short network drop resumes the same session, and what was asked for is still there.
            if (!wasSuspended) attach(session, resumed = true)
        }
        override fun onSessionEnded(session: CastSession, error: Int) = detach()
        override fun onSessionStartFailed(session: CastSession, error: Int) {
            DebugLog.log("cast", "Could not connect to the TV, code $error")
            detach()
        }
        override fun onSessionResumeFailed(session: CastSession, error: Int) = detach()
        override fun onSessionStarting(session: CastSession) {}
        override fun onSessionEnding(session: CastSession) {}
        override fun onSessionResuming(session: CastSession, sessionId: String) {}
        override fun onSessionSuspended(session: CastSession, reason: Int) {}
    }

    init {
        cast.sessionManager.addSessionManagerListener(sessions, CastSession::class.java)
        router.addCallback(selector, routes)
        // A session from before the app was reopened carries on.
        cast.sessionManager.currentCastSession?.takeIf { it.isConnected }?.let { attach(it, resumed = true) }
        refresh()
    }

    /** Looks harder for TVs while the list is open. */
    fun search(on: Boolean) {
        router.addCallback(selector, routes, if (on) MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN else 0)
        refresh()
    }

    fun connect(tv: CastTv) {
        router.routes.firstOrNull { it.id == tv.id }?.let { router.selectRoute(it) }
    }

    fun disconnect() {
        cast.sessionManager.endCurrentSession(true)
        detach()
    }

    /** Puts a live stream on the TV. Asking for the one already there does nothing. */
    fun play(url: String, title: String, subtitle: String?, logo: String?) {
        if (client == null) return
        if (holdLive) {
            holdLive = false
            loaded = url
            return
        }
        if (url == loaded && error == null) return
        val type = castContentType(url)
        if (type == null) {
            stopLive()
            error = "This channel's stream type cannot be cast"
            return
        }
        isTitle = false
        val info = media(url, type, MediaInfo.STREAM_TYPE_LIVE, MediaMetadata.MEDIA_TYPE_TV_SHOW, title, subtitle, logo)
        send(url, info.build())
    }

    /** Puts a movie or episode on the TV from [startMs], as the start of a new queue. */
    fun playTitle(next: CastTitle, startMs: Long) {
        val remote = client ?: return
        holdLive = false
        isTitle = true
        clearQueue()
        val item = queueItem(next)
        if (item == null) {
            stop()
            error = "This file type cannot be cast"
            return
        }
        loaded = next.url
        started = false
        error = null
        titleKey = next.key
        titleSession = next.session
        queued = mutableListOf(next.key)
        val mine = ++load
        DebugLog.log("cast", "Casting a title from ${DebugLog.hostOf(next.url)}")
        remote.queueLoad(arrayOf(item), 0, MediaStatus.REPEAT_MODE_REPEAT_OFF, startMs, null)
            .setResultCallback { result -> answered(mine, result.status.isSuccess, result.status.statusCode) }
    }

    /**
     * Adds what plays after the title on the TV, in order. The TV moves on to these by itself, with the
     * phone locked or away. Ones already queued are left alone.
     */
    fun queueTitles(next: List<CastTitle>) {
        val remote = client ?: return
        if (!isTitle || queued.isEmpty()) return
        val added = next.filter { it.key !in queued }.mapNotNull { title -> queueItem(title)?.let { title.key to it } }
        if (added.isEmpty()) return
        queued.addAll(added.map { it.first })
        remote.queueInsertItems(added.map { it.second }.toTypedArray(), MediaQueueItem.INVALID_ITEM_ID, null)
    }

    private fun queueItem(title: CastTitle): MediaQueueItem? {
        val type = castTitleType(title.url) ?: return null
        val info = media(title.url, type, MediaInfo.STREAM_TYPE_BUFFERED, MediaMetadata.MEDIA_TYPE_MOVIE, title.title, title.subtitle, title.art)
            .setCustomData(JSONObject().put("key", title.key).put("session", title.session))
        if (title.subtitles.isNotEmpty()) {
            info.setMediaTracks(
                title.subtitles.map {
                    MediaTrack.Builder(it.id, MediaTrack.TYPE_TEXT)
                        .setSubtype(MediaTrack.SUBTYPE_SUBTITLES)
                        .setName(it.name)
                        .setContentId(it.url)
                        .setContentType("text/vtt")
                        .build()
                }
            )
        }
        val item = MediaQueueItem.Builder(info.build()).setAutoplay(true).setPreloadTime(10.0)
        title.active?.let { item.setActiveTrackIds(longArrayOf(it)) }
        return item.build()
    }

    private fun clearQueue() {
        queued = mutableListOf()
        titleKey = null
        titleSession = null
        finishedKey = null
    }

    /** Null until the TV has the title that was asked for. */
    fun titleProgress(): CastProgress? {
        val remote = client ?: return null
        if (!isTitle || !started) return null
        val state = remote.playerState
        if (state == MediaStatus.PLAYER_STATE_IDLE || state == MediaStatus.PLAYER_STATE_UNKNOWN) return null
        return CastProgress(
            remote.approximateStreamPosition,
            remote.streamDuration.coerceAtLeast(0L),
            playing = state != MediaStatus.PLAYER_STATE_PAUSED,
            buffering = state == MediaStatus.PLAYER_STATE_BUFFERING
        )
    }

    fun togglePause() {
        val remote = client ?: return
        if (remote.playerState == MediaStatus.PLAYER_STATE_PAUSED) remote.play() else remote.pause()
    }

    fun seek(positionMs: Long) {
        client?.seek(MediaSeekOptions.Builder().setPosition(positionMs.coerceAtLeast(0L)).build())
    }

    /** Switches a subtitle on, or all of them off. */
    fun showSubtitle(id: Long?) {
        client?.setActiveMediaTracks(if (id == null) LongArray(0) else longArrayOf(id))
    }

    /** Takes a live channel off the TV, so the provider connection is free, and stays connected. */
    fun stopLive() {
        if (!isTitle) stop()
    }

    /** Takes the movie or episode off the TV and stays connected. */
    fun stopTitle() {
        if (isTitle) stop()
    }

    private fun stop() {
        if (loaded == null) return
        loaded = null
        started = false
        load++
        error = null
        clearQueue()
        client?.stop()
    }

    private fun media(
        url: String,
        type: String,
        streamType: Int,
        kind: Int,
        title: String,
        subtitle: String?,
        art: String?
    ): MediaInfo.Builder {
        val metadata = MediaMetadata(kind).apply {
            putString(MediaMetadata.KEY_TITLE, title)
            if (subtitle != null) putString(MediaMetadata.KEY_SUBTITLE, subtitle)
            if (!art.isNullOrBlank()) addImage(WebImage(Uri.parse(art)))
        }
        return MediaInfo.Builder(url).setStreamType(streamType).setContentType(type).setMetadata(metadata)
    }

    private fun send(url: String, info: MediaInfo) {
        val remote = client ?: return
        clearQueue()
        loaded = url
        started = false
        error = null
        val mine = ++load
        DebugLog.log("cast", "Casting ${info.contentType} from ${DebugLog.hostOf(url)}")
        remote.load(MediaLoadRequestData.Builder().setMediaInfo(info).setAutoplay(true).build())
            .setResultCallback { result -> answered(mine, result.status.isSuccess, result.status.statusCode) }
    }

    private fun answered(mine: Int, ok: Boolean, code: Int) {
        if (mine != load || ok) return
        DebugLog.log("cast", "The TV refused the stream, code $code")
        failed()
    }

    fun release() {
        router.removeCallback(routes)
        cast.sessionManager.removeSessionManagerListener(sessions, CastSession::class.java)
        client?.unregisterCallback(status)
    }

    private fun failed() {
        error = "$deviceName could not play this"
    }

    private fun attach(next: CastSession, resumed: Boolean = false) {
        // Already following this one. Starting over would lose track of what was just loaded.
        if (next === session && client != null) return
        client?.unregisterCallback(status)
        session = next
        client = next.remoteMediaClient?.also { it.registerCallback(status) }
        loaded = null
        started = false
        error = null
        holdLive = resumed && client?.mediaInfo?.streamType == MediaInfo.STREAM_TYPE_BUFFERED
        isTitle = holdLive
        clearQueue()
        deviceName = next.castDevice?.friendlyName ?: "the TV"
    }

    private fun detach() {
        client?.unregisterCallback(status)
        session = null
        client = null
        loaded = null
        started = false
        isTitle = false
        holdLive = false
        clearQueue()
        load++
        error = null
        deviceName = null
    }

    private fun refresh() {
        tvs = router.routes
            .filter { !it.isDefault && it.isEnabled && it.matchesSelector(selector) }
            .map { CastTv(it.id, it.name) }
            .sortedBy { it.name.lowercase() }
    }

    companion object {
        /** Null on a phone without Google Play services, where there is nothing to cast with. */
        fun create(context: Context): CastController? = runCatching {
            val app = context.applicationContext
            @Suppress("DEPRECATION")
            CastController(app, CastContext.getSharedInstance(app))
        }.onFailure { DebugLog.log("cast", "Casting is not available", it) }.getOrNull()
    }
}
