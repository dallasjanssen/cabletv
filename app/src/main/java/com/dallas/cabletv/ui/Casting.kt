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
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.SessionProvider
import com.google.android.gms.cast.framework.media.CastMediaOptions
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.images.WebImage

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

/**
 * Casting live TV from the phone to a Chromecast. The TV fetches the stream itself, so the phone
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
    private var loaded: String? = null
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
            if (remote.playerState == MediaStatus.PLAYER_STATE_IDLE && remote.idleReason == MediaStatus.IDLE_REASON_ERROR) {
                DebugLog.log("cast", "The TV reported a playback error")
                failed()
            }
        }
    }

    private val sessions = object : SessionManagerListener<CastSession> {
        override fun onSessionStarted(session: CastSession, sessionId: String) = attach(session)
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = attach(session)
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
        cast.sessionManager.currentCastSession?.takeIf { it.isConnected }?.let { attach(it) }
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

    /** Puts a stream on the TV. Asking for the one already there does nothing. */
    fun play(url: String, title: String, subtitle: String?, logo: String?) {
        val remote = client ?: return
        if (url == loaded && error == null) return
        val type = castContentType(url)
        if (type == null) {
            stopMedia()
            error = "This channel's stream type cannot be cast"
            return
        }
        loaded = url
        error = null
        val mine = ++load
        val metadata = MediaMetadata(MediaMetadata.MEDIA_TYPE_TV_SHOW).apply {
            putString(MediaMetadata.KEY_TITLE, title)
            if (subtitle != null) putString(MediaMetadata.KEY_SUBTITLE, subtitle)
            if (!logo.isNullOrBlank()) addImage(WebImage(Uri.parse(logo)))
        }
        val media = MediaInfo.Builder(url)
            .setStreamType(MediaInfo.STREAM_TYPE_LIVE)
            .setContentType(type)
            .setMetadata(metadata)
            .build()
        DebugLog.log("cast", "Casting $type from ${DebugLog.hostOf(url)}")
        remote.load(MediaLoadRequestData.Builder().setMediaInfo(media).setAutoplay(true).build())
            .setResultCallback { result ->
                if (mine == load && !result.status.isSuccess) {
                    DebugLog.log("cast", "The TV refused the stream, code ${result.status.statusCode}")
                    failed()
                }
            }
    }

    /** Takes the stream off the TV, so the provider connection is free, and stays connected. */
    fun stopMedia() {
        if (loaded == null) return
        loaded = null
        load++
        error = null
        client?.stop()
    }

    fun release() {
        router.removeCallback(routes)
        cast.sessionManager.removeSessionManagerListener(sessions, CastSession::class.java)
        client?.unregisterCallback(status)
    }

    private fun failed() {
        error = "$deviceName could not play this channel"
    }

    private fun attach(next: CastSession) {
        client?.unregisterCallback(status)
        session = next
        client = next.remoteMediaClient?.also { it.registerCallback(status) }
        loaded = null
        error = null
        deviceName = next.castDevice?.friendlyName ?: "the TV"
    }

    private fun detach() {
        client?.unregisterCallback(status)
        session = null
        client = null
        loaded = null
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
