package com.dallas.cabletv.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.LayoutInflater
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import com.dallas.cabletv.data.cleanDisplayName
import com.dallas.cabletv.data.liveMediaItem
import com.dallas.cabletv.data.ConnectionGate
import com.dallas.cabletv.data.DebugLog
import com.dallas.cabletv.data.DisplaySync
import com.dallas.cabletv.data.PlayerOptionsStore
import com.dallas.cabletv.data.TrackMemory
import com.dallas.cabletv.data.newPlayer
import com.dallas.cabletv.data.playbackHttpStatus
import com.dallas.cabletv.data.proxiedStreamUrl
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.dallas.cabletv.R
import com.dallas.cabletv.data.EpgCache
import com.dallas.cabletv.data.LiveChannel
import com.dallas.cabletv.data.NowNext
import com.dallas.cabletv.data.Program
import com.dallas.cabletv.data.WatchStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * The live TV player. It lives for the whole app, so Home and the guide can keep the channel
 * playing behind them, and coming back to full screen never reloads the stream.
 */
class LivePlayer(private val context: Context) {
    private val optionsStore = PlayerOptionsStore(context)
    var exo by mutableStateOf(newPlayer(context))
        private set
    /** Picture choices the current player was built with. A change means it has to be built again. */
    private var builtEngine = optionsStore.load().engineSignature()
    var buffering by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    /** True when the failure is the provider's stream cap, not a missing signal. */
    var limited by mutableStateOf(false)
        private set
    /**
     * Covers the previous picture while a new channel is resolving or buffering.
     * Stays false when that option is off, so the last frame remains.
     */
    var zapBlack by mutableStateOf(false)
        private set
    /** False once the viewer pauses. It follows playWhenReady, so it stays true while the stream buffers. */
    var playing by mutableStateOf(true)
        private set
    /** True once the viewer paused or moved back, so Left and Right skip instead of opening the channel list. */
    var behindLive by mutableStateOf(false)
        private set
    /** Goes up each time a replay plays to its end, so the app can return to the live channel. */
    var replayEnds by mutableIntStateOf(0)
        private set
    /** Goes up when Try again has no address to reload, so the app looks the channel up again. */
    var reloadRequests by mutableIntStateOf(0)
        private set
    var resizeMode by mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT)

    // The address asked for, and the one actually loaded, which differs after a fallback.
    private var requested: String? = null
    private var url: String? = null
    private var fallback: String? = null
    private var triedFallback = false
    private var played = false
    private var retries = 0
    private var replay = false
    /** This player is counting against the provider's stream cap. */
    private var holdsConnection = false
    private var lastFrameRate = 0f
    // A live stream that keeps ending soon after it starts is counted, so it ends in No signal
    // instead of being loaded again forever.
    private var readyAt = 0L
    private var quickEnds = 0
    private val handler = Handler(Looper.getMainLooper())
    // Channels whose main stream the provider refused, mapped to the MPEG-TS address that worked instead.
    private val fallbackFor = HashMap<String, String>()

    private val listener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            DebugLog.log("live", "Player error ${error.errorCodeName}", error)
            // One switch from HLS to MPEG-TS when the panel refuses the stream before it plays.
            val status = playbackHttpStatus(error)
            val fb = fallback
            if (!played && !triedFallback && !fb.isNullOrBlank() && fb != url && status != null && status >= 400) {
                triedFallback = true
                requested?.let { fallbackFor[it] = fb }
                load(fb)
                return
            }
            // Paused for longer than the provider keeps: start again at the live edge, without waiting.
            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW && retries < MAX_RETRIES) {
                retries++
                behindLive = false
                handler.post {
                    exo.seekToDefaultPosition()
                    exo.prepare()
                    exo.playWhenReady = true
                }
                return
            }
            retryLater(reload = false)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            DebugLog.log("live", "Playback " + when (playbackState) {
                Player.STATE_IDLE -> "idle"
                Player.STATE_BUFFERING -> "buffering"
                Player.STATE_READY -> "ready"
                Player.STATE_ENDED -> "ended"
                else -> "unknown"
            })
            buffering = playbackState == Player.STATE_BUFFERING
            if (playbackState == Player.STATE_READY) {
                played = true
                retries = 0
                failed = false
                zapBlack = false
                readyAt = SystemClock.elapsedRealtime()
                reportFrameRate()
            }
            if (playbackState == Player.STATE_ENDED) {
                // A replay that finished goes back to live. A live stream that the provider closed loads again.
                if (replay) {
                    replayEnds++
                } else {
                    quickEnds = if (SystemClock.elapsedRealtime() - readyAt < QUICK_END_MS) quickEnds + 1 else 0
                    if (quickEnds >= MAX_QUICK_ENDS) {
                        zapBlack = false
                        failed = true
                    } else {
                        retryLater(reload = true)
                    }
                }
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            DebugLog.log("live", "Picture ${videoSize.width}x${videoSize.height}")
            reportFrameRate()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            playing = playWhenReady
            // Any pause, by the viewer or by another app taking the sound, leaves the picture behind live.
            if (!playWhenReady && requested != null) behindLive = true
        }
    }

    // Catches a picture that freezes without an error: jump to the live edge, then reload, then give up.
    private val watchdog = StallWatchdog(
        tag = "live",
        player = { exo },
        active = { url != null && !failed && !replay },
        onStall = { step ->
            val target = url
            when {
                target == null -> Unit
                step == 1 -> runCatching {
                    exo.seekToDefaultPosition()
                    exo.prepare()
                    exo.playWhenReady = true
                }
                step == 2 -> runCatching {
                    exo.setMediaItem(liveMediaItem(target))
                    exo.prepare()
                    exo.playWhenReady = true
                }
                else -> {
                    buffering = false
                    zapBlack = false
                    failed = true
                    exo.stop()
                }
            }
        }
    )

    init {
        exo.addListener(listener)
        watchdog.start()
        SleepTimer.attach { stop() }
        ConnectionGate.setLimit(optionsStore.load().maxConnections)
    }

    /**
     * Builds a new player when buffer size, decoders, the user agent, audio offset, passthrough,
     * or tunneling changed. Those are fixed at creation. The stream that was on is loaded again.
     * The old player is returned so the caller can drop it after the picture has moved across.
     */
    fun replaceEngine(): ExoPlayer? {
        val next = optionsStore.load().engineSignature()
        if (next == builtEngine) return null
        val resume = url
        val wasPlaying = playing
        exo.removeListener(listener)
        val retired = exo
        val created = newPlayer(context)
        exo = created
        builtEngine = next
        created.addListener(listener)
        lastFrameRate = 0f
        if (resume != null) {
            load(resume)
            if (!wasPlaying) created.pause()
        }
        return retired
    }

    // Most failures are brief, so retry a few times before saying there is no signal.
    private fun retryLater(reload: Boolean) {
        if (retries >= MAX_RETRIES) {
            zapBlack = false
            failed = true
            return
        }
        retries++
        handler.postDelayed({
            val target = url
            runCatching {
                if (reload && target != null) exo.setMediaItem(liveMediaItem(target))
                exo.prepare()
                exo.playWhenReady = true
            }.onFailure {
                buffering = false
                zapBlack = false
                failed = true
            }
        }, 2000)
    }

    /**
     * Starts a stream. Asking for the one already playing does nothing. [fallbackUrl] is an MPEG-TS
     * address tried once if the provider refuses [newUrl] before it plays. Replays pass none, and
     * [replay] true, so the end of a replay returns to live instead of loading it again.
     */
    fun play(newUrl: String, fallbackUrl: String? = null, replay: Boolean = false) {
        val options = optionsStore.load()
        val target = proxiedStreamUrl(newUrl, options.udpProxy)
        val alt = fallbackUrl?.let { proxiedStreamUrl(it, options.udpProxy) }
        ConnectionGate.setLimit(options.maxConnections)
        // A cap of zero is unlimited and must not be counted, or a later release would free someone else's stream.
        if (options.maxConnections <= 0) {
            releaseConnection()
        } else if (!holdsConnection) {
            if (!ConnectionGate.tryAcquire()) {
                halt()
                limited = true
                failed = true
                return
            }
            holdsConnection = true
        }
        limited = false
        // Same length keeps the clock. Zero turns it off. A channel that is already playing does not restart it.
        SleepTimer.onPlaybackStarted(options.sleepTimerMinutes)
        if (target == requested) return
        requested = target
        fallback = alt
        this.replay = replay
        val known = fallbackFor[target]
        triedFallback = known != null
        load(known ?: target)
    }

    private fun load(target: String) {
        DebugLog.log("live", "Loading a stream from ${DebugLog.hostOf(target)}")
        handler.removeCallbacksAndMessages(null)
        url = target
        failed = false
        played = false
        retries = 0
        quickEnds = 0
        behindLive = false
        lastFrameRate = 0f
        // Hide the previous picture only for this load. A later rebuffer of the same stream does not.
        zapBlack = optionsStore.load().blackFrameOnZap
        // A track picked on the previous channel must not stick. The saved language still applies.
        runCatching {
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().clearOverrides().build()
            exo.setMediaItem(liveMediaItem(target))
            exo.prepare()
            exo.playWhenReady = true
        }.onFailure {
            buffering = false
            zapBlack = false
            failed = true
        }
    }

    /** Tries the current address again after the retries have given up. */
    fun retry() {
        val target = url
        handler.removeCallbacksAndMessages(null)
        retries = 0
        quickEnds = 0
        failed = false
        played = false
        if (target == null) {
            // Nothing was loaded, for example a portal link that did not resolve. The app looks it up again.
            buffering = true
            reloadRequests++
            return
        }
        behindLive = false
        runCatching {
            exo.setMediaItem(liveMediaItem(target))
            exo.prepare()
            exo.playWhenReady = true
        }.onFailure {
            buffering = false
            zapBlack = false
            failed = true
        }
    }

    fun togglePause() {
        if (exo.playWhenReady) pause() else resume()
    }

    fun pause() {
        exo.pause()
        behindLive = true
    }

    fun resume() {
        exo.play()
    }

    /** Jumps back to the live edge after a pause or a short rewind. */
    fun backToLive() {
        behindLive = false
        exo.seekToDefaultPosition()
        exo.play()
    }

    /** Moves within a replay, or within what is buffered of a live channel. Forward past the live edge returns to live. */
    fun seekBy(deltaMs: Long) {
        if (!replay && deltaMs > 0) {
            val edge = liveEdgeMs()
            if (edge != null && exo.currentPosition + deltaMs >= edge) {
                backToLive()
                return
            }
        }
        val duration = exo.duration
        var target = exo.currentPosition + deltaMs
        if (target < 0L) target = 0L
        if (duration != C.TIME_UNSET && duration > 0L && target > duration - 1000L) target = (duration - 1000L).coerceAtLeast(0L)
        exo.seekTo(target)
        if (deltaMs < 0) behindLive = true
    }

    /**
     * True while live playback is at the edge, so Left still opens the channel list. Normal HLS plays
     * some way behind the newest segment, so only a pause or a move back counts as behind.
     */
    fun atLiveEdge(): Boolean {
        if (failed || !behindLive) return true
        if (!playing) return false
        // A stream with no live window (plain MPEG-TS) cannot be moved through, so once it plays again it counts as live.
        val edge = liveEdgeMs() ?: return true
        return exo.currentPosition >= edge - 3_000L
    }

    // Where the player joins a live stream, in the same terms as currentPosition. Null when not live.
    private fun liveEdgeMs(): Long? {
        if (!exo.isCurrentMediaItemLive) return null
        val timeline = exo.currentTimeline
        if (timeline.isEmpty) return null
        val window = timeline.getWindow(exo.currentMediaItemIndex, Timeline.Window())
        return window.defaultPositionMs.takeIf { it != C.TIME_UNSET }
    }

    /** Stops and lets go of the provider connection, for example while a movie plays. */
    fun stop() {
        releaseConnection()
        halt()
    }

    /** Stops the previous channel while the next one's address is looked up, and shows Loading. */
    fun resolving() {
        val black = optionsStore.load().blackFrameOnZap
        // Keep the stream slot. The address lookup is about to play another channel on this same player.
        halt()
        buffering = true
        zapBlack = black
    }

    /** Stops the previous channel and shows the no-signal message, for a channel whose address was not found. */
    fun fail() {
        releaseConnection()
        halt()
        failed = true
    }

    fun release() {
        watchdog.stop()
        handler.removeCallbacksAndMessages(null)
        releaseConnection()
        exo.removeListener(listener)
        exo.release()
    }

    private fun halt() {
        handler.removeCallbacksAndMessages(null)
        requested = null
        url = null
        buffering = false
        failed = false
        limited = false
        zapBlack = false
        exo.stop()
    }

    private fun releaseConnection() {
        if (!holdsConnection) return
        holdsConnection = false
        ConnectionGate.release()
    }

    /** The panel follows the video rate once the player actually reports one. */
    private fun reportFrameRate() {
        val rate = exo.videoFormat?.frameRate ?: return
        if (rate <= 0f || !rate.isFinite() || rate == lastFrameRate) return
        lastFrameRate = rate
        val activity = context.findActivity() ?: return
        DisplaySync.apply(activity, rate, optionsStore.load())
    }

    private companion object {
        const val MAX_RETRIES = 4
        const val QUICK_END_MS = 15_000L
        const val MAX_QUICK_ENDS = 3
    }
}

private fun Context.findActivity(): Activity? {
    var current = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

/** The live picture. The app places it full screen, or in the guide's corner preview. */
@Composable
fun LiveVideo(player: LivePlayer, modifier: Modifier = Modifier) {
    val resize = player.resizeMode
    val cover = player.zapBlack
    val engine = player.exo
    Box(modifier) {
        AndroidView(
            factory = { ctx ->
                (LayoutInflater.from(ctx).inflate(R.layout.live_player_view, null) as PlayerView).also { it.player = engine }
            },
            update = { view ->
                if (view.player !== engine) view.player = engine
                view.resizeMode = resize
            },
            onRelease = { it.player = null },
            modifier = Modifier.fillMaxSize()
        )
        if (cover) {
            // The new channel is not on screen yet. The previous frame stays when this is off.
            Box(Modifier.fillMaxSize().background(Color.Black))
        }
    }
}

private enum class LivePanel { None, Options, Channels, Replay, Tracks, Cast }

/**
 * Full-screen live TV. Up and down change channel. OK opens a bar with everything you can do,
 * Left opens the channel list, and number keys jump to a channel. Every action is also a button,
 * so a remote with only arrows, OK and Back can reach all of it.
 * [onTune] is a direct choice by index and asks for the PIN on a locked channel. [onStep] moves up
 * or down by one and skips locked channels. [overlayOpen] is true while the PIN pad or a reminder
 * is on top, so the screen takes focus back when it closes.
 *
 * On a phone a tap shows or hides the controls and a swipe up or down changes channel. See TouchPlayer.kt.
 */
@Composable
fun LiveTvScreen(
    channels: List<LiveChannel>,
    index: Int,
    player: LivePlayer,
    guide: GuideData,
    favorites: Set<String>,
    recents: List<String>,
    group: String,
    onGroupChange: (String) -> Unit,
    loading: Boolean,
    error: String?,
    canReplay: Boolean,
    replaying: Boolean,
    onTune: (Int) -> Unit,
    onPreview: (String?) -> Unit,
    onStep: (Int) -> Unit,
    onToggleFavorite: (LiveChannel) -> Unit,
    pinnedGroups: Set<String>,
    onTogglePin: (String) -> Unit,
    onReplay: (LiveChannel, Program) -> Unit,
    onReturnToLive: () -> Unit,
    onOpenGuide: () -> Unit,
    onOpenHome: () -> Unit,
    onOpenSearch: () -> Unit,
    onLastChannel: () -> Unit,
    onExit: () -> Unit,
    onMultiView: () -> Unit,
    onRecord: (LiveChannel, Program) -> Unit,
    showToast: (String) -> Unit,
    locked: Boolean = false,
    onUnlock: () -> Unit = {},
    overlayOpen: Boolean = false,
    onReload: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    cast: CastController? = null
) {
    val context = LocalContext.current
    val current = channels.getOrNull(index)
    val nn = current?.let { guide.nowNext(it) }
    val optionsStore = remember { PlayerOptionsStore(context) }
    var options by remember { mutableStateOf(optionsStore.load()) }
    var panel by remember { mutableStateOf(LivePanel.None) }
    var bannerTick by remember { mutableIntStateOf(1) }
    var showBanner by remember { mutableStateOf(false) }
    var digits by remember { mutableStateOf("") }
    // A typed number that matched no channel. The overlay keeps it for a few seconds so the viewer can see why nothing tuned.
    var missed by remember { mutableStateOf("") }
    var lastKey by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var exitHint by remember { mutableStateOf(false) }
    var exitAt by remember { mutableLongStateOf(0L) }
    // OK waits for key-up when a long press is mapped, so the short action does not also run.
    var okPending by remember { mutableStateOf(false) }
    var okWasLong by remember { mutableStateOf(false) }
    var consumeBackUp by remember { mutableStateOf(false) }
    // A long Back is not also the short Back that follows it on key-up.
    var suppressBackUntil by remember { mutableLongStateOf(0L) }
    val rootFocus = remember { FocusRequester() }
    val emptyAction = remember { FocusRequester() }
    // With no channels to show, Try again and Settings take the remote instead of the screen.
    val emptyActions = channels.isEmpty() && !loading
    val touch = LocalTouch.current
    val turn = if (touch) rememberScreenTurn() else null
    // The phone's controls, and a count of taps on them, so they hide a few seconds after the last one.
    var controls by remember { mutableStateOf(false) }
    var controlsTick by remember { mutableIntStateOf(0) }

    // The channel the list highlights plays as a preview. OK keeps it. Any other way out of the list
    // (Back, Right, the timeout, a key that changes panel) returns to the channel that was playing.
    LaunchedEffect(panel) {
        if (panel != LivePanel.Channels) onPreview(null)
    }
    DisposableEffect(Unit) {
        onDispose { onPreview(null) }
    }

    fun close() {
        panel = LivePanel.None
    }

    fun tune(newIndex: Int) {
        if (channels.isEmpty()) return
        onTune((newIndex + channels.size) % channels.size)
        digits = ""
        missed = ""
        bannerTick++
    }

    fun step(delta: Int) {
        if (channels.isEmpty()) return
        onStep(delta)
        digits = ""
        bannerTick++
    }

    // Tunes to the typed number. OK and the fourth digit do this at once, otherwise a short pause does.
    // A number with no channel tunes nothing. The overlay says so, in place of a toast.
    fun confirmDigits() {
        val typed = digits
        digits = ""
        if (typed.isEmpty()) return
        val target = channels.indexOfFirst { it.number.toString() == typed }
        if (target >= 0) {
            panel = LivePanel.None
            missed = ""
            tune(target)
        } else {
            missed = typed
        }
    }

    fun pipIfHome() {
        if (options.pipOnHome) (context as? Activity)?.let { enterPictureInPicture(it) }
    }

    /** False when this screen does not know the action, so the key keeps what it already did. */
    fun runRemote(action: String): Boolean {
        when (action) {
            "none" -> Unit
            "guide" -> onOpenGuide()
            "channel_list" -> {
                showBanner = false
                panel = LivePanel.Channels
            }
            "info" -> {
                panel = LivePanel.None
                bannerTick++
            }
            "previous_channel" -> {
                panel = LivePanel.None
                onLastChannel()
                bannerTick++
            }
            "next_channel" -> {
                panel = LivePanel.None
                step(1)
            }
            "rewind" -> {
                player.seekBy(-options.skipBackSec * 1000L)
                bannerTick++
            }
            "favorites" -> {
                val ch = current ?: return true
                val adding = ch.id !in favorites
                onToggleFavorite(ch)
                showToast(if (adding) "Added ${ch.name} to favorites" else "Removed ${ch.name} from favorites")
            }
            "search" -> onOpenSearch()
            "home" -> {
                pipIfHome()
                onOpenHome()
            }
            "pip" -> {
                (context as? Activity)?.let { enterPictureInPicture(it) }
            }
            "tracks" -> {
                showBanner = false
                panel = LivePanel.Tracks
            }
            "multiview" -> onMultiView()
            else -> return false
        }
        return true
    }

    fun takeMapped(key: String): Boolean {
        val action = RemoteActions.actionFor(key, options) ?: return false
        return runRemote(action)
    }

    fun leave() {
        pipIfHome()
        onExit()
    }

    // The first Back only warns. The second, inside two seconds, is the one that leaves.
    fun confirmLeave() {
        if (!options.doubleBackToExit) {
            leave()
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (exitHint && now - exitAt < 2_000L) {
            exitHint = false
            leave()
        } else {
            exitAt = now
            exitHint = true
        }
    }

    fun cycleSleep() {
        val next = nextSleepMinutes(options.sleepTimerMinutes)
        val updated = options.copy(sleepTimerMinutes = next)
        options = updated
        optionsStore.save(updated)
        SleepTimer.choose(next)
    }

    // On a phone one Back is enough. The remote's key choices do not apply there.
    fun touchBack() {
        if (replaying) onReturnToLive() else leave()
    }

    // Leaving is the Back that has nothing left to close. A panel's Back stays a single press.
    BackHandler(enabled = panel == LivePanel.None) {
        if (touch) {
            touchBack()
            return@BackHandler
        }
        if (SystemClock.elapsedRealtime() < suppressBackUntil) return@BackHandler
        val action = RemoteActions.actionFor("back", options)
        if (action != null) {
            if (action != "none") runRemote(action)
            return@BackHandler
        }
        if (replaying) onReturnToLive() else confirmLeave()
    }
    BackHandler(enabled = panel != LivePanel.None) { close() }

    // With no panel open, the screen itself holds focus so it receives the remote's keys. This runs
    // again when the PIN pad or a reminder closes, so the next key press is not lost.
    LaunchedEffect(panel, overlayOpen, emptyActions) {
        // A PIN pad or a reminder on top closes the options bar or channel list, so focus has one place to come back to.
        if (overlayOpen && panel != LivePanel.None) panel = LivePanel.None
        if (panel != LivePanel.None || overlayOpen) return@LaunchedEffect
        withFrameNanos { }
        if (emptyActions) runCatching { emptyAction.requestFocus() } else runCatching { rootFocus.requestFocus() }
    }

    LaunchedEffect(bannerTick, options.infoTimeoutSec) {
        showBanner = true
        delay(options.infoTimeoutSec.coerceAtLeast(1) * 1000L)
        showBanner = false
    }

    LaunchedEffect(exitHint) {
        if (!exitHint) return@LaunchedEffect
        delay(2_000)
        exitHint = false
    }

    // The same wait used before a channel counts as recently watched.
    LaunchedEffect(current?.id) {
        val id = current?.id ?: return@LaunchedEffect
        delay(600)
        WatchStats.record(context, id)
    }

    // A dead channel is tried again every so often, so a short network drop recovers by itself.
    LaunchedEffect(player.failed, player.limited) {
        // A full connection cap stays on screen until OK. A dead channel is tried again by itself.
        if (!player.failed || player.limited) return@LaunchedEffect
        delay(15_000)
        if (player.failed) player.retry()
    }

    LaunchedEffect(controls, controlsTick, player.playing, panel) {
        if (!controls || !player.playing || panel != LivePanel.None) return@LaunchedEffect
        delay(4_000)
        controls = false
    }

    // The options bar and channel list close by themselves after a while without a key press.
    // On a phone they stay until they are closed.
    LaunchedEffect(panel, lastKey) {
        if (touch) return@LaunchedEffect
        val wait = when (panel) {
            LivePanel.Options -> 10_000L
            // Long enough to read through a category without the list vanishing.
            LivePanel.Channels -> 60_000L
            else -> return@LaunchedEffect
        }
        delay(wait)
        close()
    }

    // Typed channel numbers tune once the viewer pauses.
    LaunchedEffect(digits) {
        if (digits.isEmpty()) return@LaunchedEffect
        delay(1400)
        confirmDigits()
    }

    // A number that matched no channel leaves the overlay after a few seconds.
    LaunchedEffect(missed) {
        if (missed.isEmpty()) return@LaunchedEffect
        delay(2_500)
        missed = ""
    }

    Box(
        Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { ev ->
                val native = ev.nativeKeyEvent
                val code = native.keyCode
                val down = ev.type == KeyEventType.KeyDown
                val up = ev.type == KeyEventType.KeyUp
                if (!down && !up) return@onPreviewKeyEvent false
                val ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER
                // Back that only closes a panel is left for that panel. A mapped Back applies when nothing is open.
                if (code == KeyEvent.KEYCODE_BACK) {
                    if (touch) return@onPreviewKeyEvent false
                    if (panel != LivePanel.None) return@onPreviewKeyEvent false
                    if (up && consumeBackUp) {
                        consumeBackUp = false
                        return@onPreviewKeyEvent true
                    }
                    if (down && native.isLongPress) {
                        val action = RemoteActions.actionFor("long_back", options)
                        if (action != null) {
                            consumeBackUp = true
                            suppressBackUntil = SystemClock.elapsedRealtime() + 600L
                            return@onPreviewKeyEvent runRemote(action)
                        }
                    }
                    return@onPreviewKeyEvent false
                }
                if (up) {
                    if (!(okPending && ok)) return@onPreviewKeyEvent false
                    okPending = false
                    if (okWasLong) {
                        okWasLong = false
                        return@onPreviewKeyEvent true
                    }
                    val action = RemoteActions.actionFor("ok", options)
                    if (action != null && runRemote(action)) return@onPreviewKeyEvent true
                    showBanner = false
                    panel = LivePanel.Options
                    return@onPreviewKeyEvent true
                }
                lastKey = System.currentTimeMillis()
                if (okPending && !ok) {
                    okPending = false
                    okWasLong = false
                }
                val digit = when (code) {
                    in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> code - KeyEvent.KEYCODE_0
                    in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> code - KeyEvent.KEYCODE_NUMPAD_0
                    else -> -1
                }
                if (digit >= 0 && panel != LivePanel.Tracks && channels.isNotEmpty()) {
                    missed = ""
                    if (digits.length < 4) digits += digit.toString()
                    if (digits.length == 4) confirmDigits()
                    return@onPreviewKeyEvent true
                }
                if (ok && digits.isNotEmpty()) {
                    confirmDigits()
                    return@onPreviewKeyEvent true
                }
                if (native.repeatCount > 0 && okPending && ok) {
                    if (native.isLongPress) {
                        val action = RemoteActions.actionFor("long_ok", options)
                        if (action != null) {
                            okWasLong = runRemote(action)
                            return@onPreviewKeyEvent true
                        }
                    }
                    return@onPreviewKeyEvent true
                }
                when (code) {
                    KeyEvent.KEYCODE_CHANNEL_UP -> { panel = LivePanel.None; step(1); return@onPreviewKeyEvent true }
                    KeyEvent.KEYCODE_CHANNEL_DOWN -> { panel = LivePanel.None; step(-1); return@onPreviewKeyEvent true }
                    KeyEvent.KEYCODE_GUIDE -> { onOpenGuide(); return@onPreviewKeyEvent true }
                    KeyEvent.KEYCODE_LAST_CHANNEL -> { panel = LivePanel.None; onLastChannel(); return@onPreviewKeyEvent true }
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                        val action = RemoteActions.actionFor("play_pause", options)
                        if (action != null && runRemote(action)) return@onPreviewKeyEvent true
                        player.togglePause()
                        return@onPreviewKeyEvent true
                    }
                    KeyEvent.KEYCODE_MEDIA_PLAY -> {
                        player.resume()
                        return@onPreviewKeyEvent true
                    }
                    KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                        player.pause()
                        return@onPreviewKeyEvent true
                    }
                    KeyEvent.KEYCODE_MEDIA_REWIND -> {
                        if (replaying || !player.atLiveEdge()) {
                            player.seekBy(-options.skipBackSec * 1000L)
                            bannerTick++
                            return@onPreviewKeyEvent true
                        }
                        return@onPreviewKeyEvent false
                    }
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                        if (replaying || !player.atLiveEdge()) {
                            player.seekBy(options.skipForwardSec * 1000L)
                            bannerTick++
                            return@onPreviewKeyEvent true
                        }
                        return@onPreviewKeyEvent false
                    }
                }
                // The Try again and Settings buttons handle their own keys.
                if (channels.isEmpty()) return@onPreviewKeyEvent false
                if (panel == LivePanel.Options && code == KeyEvent.KEYCODE_DPAD_DOWN) {
                    close()
                    return@onPreviewKeyEvent true
                }
                // An open panel keeps arrows, OK and Back. Number entry already ran above.
                if (panel != LivePanel.None) return@onPreviewKeyEvent false
                if (locked && ok) {
                    onUnlock()
                    return@onPreviewKeyEvent true
                }
                if (player.failed && ok) {
                    player.retry()
                    return@onPreviewKeyEvent true
                }
                val skipping = !locked && !player.failed && (replaying || !player.atLiveEdge())
                when (code) {
                    KeyEvent.KEYCODE_DPAD_UP -> if (takeMapped("up")) true else { step(1); true }
                    KeyEvent.KEYCODE_DPAD_DOWN -> if (takeMapped("down")) true else { step(-1); true }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (takeMapped("left")) return@onPreviewKeyEvent true
                        if (skipping) {
                            player.seekBy(-options.skipBackSec * 1000L)
                            bannerTick++
                        } else {
                            panel = LivePanel.Channels
                        }
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (takeMapped("right")) return@onPreviewKeyEvent true
                        if (skipping) player.seekBy(options.skipForwardSec * 1000L)
                        bannerTick++
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
                    KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> {
                        // Menu and Info stay "open options". OK can be held when a long press is mapped.
                        if (ok && RemoteActions.actionFor("long_ok", options) != null) {
                            okPending = true
                            okWasLong = false
                            return@onPreviewKeyEvent true
                        }
                        if (ok && takeMapped("ok")) return@onPreviewKeyEvent true
                        showBanner = false
                        panel = LivePanel.Options
                        true
                    }
                    else -> false
                }
            }
            .focusRequester(rootFocus)
            .focusable()
            .then(
                if (touch) Modifier else Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    // A mouse click opens the options bar, like OK on a remote.
                    when {
                        panel != LivePanel.None -> close()
                        locked -> onUnlock()
                        channels.isNotEmpty() -> { panel = LivePanel.Options }
                    }
                }
            )
    ) {
        // What a phone says in place of the picture. The TV has its own wording below.
        val problem = when {
            !touch -> null
            channels.isEmpty() && loading -> TouchProblem("Finding your channels", "This takes a few seconds the first time.", null, null) {}
            channels.isEmpty() && error != null ->
                TouchProblem("Your channels did not load", "${error.trim().trimEnd('.')}. Check your login in Settings, Live TV.", "Try again", TvIcons.Replay, onReload)
            channels.isEmpty() -> TouchProblem("No channels yet", "Add your TV provider in Settings, Live TV.", "Settings", TvIcons.Settings, onOpenSettings)
            locked -> TouchProblem("This channel is locked", "Enter the PIN to watch it, or pick another channel.", "Enter PIN", TvIcons.Lock, onUnlock)
            cast?.deviceName != null -> TouchProblem(
                cast.error ?: "Casting to ${cast.deviceName}",
                if (cast.error == null) "Change channels here and the TV follows." else "Try another channel, or watch on this phone.",
                "Stop casting", TvIcons.Cast
            ) { cast.disconnect() }
            player.failed && replaying -> TouchProblem("The replay did not start", "The provider did not send this replay.", "Try again", TvIcons.Replay) { player.retry() }
            player.failed && player.limited ->
                TouchProblem("Too many streams for this provider", "Stop a recording or another picture, then try again.", "Try again", TvIcons.Replay) { player.retry() }
            player.failed -> TouchProblem("No signal on ${current?.name ?: "this channel"}", "The provider is not sending this channel right now.", "Try again", TvIcons.Replay) { player.retry() }
            else -> null
        }
        val showControls = touch && (controls || problem != null)
        if (touch) {
            Box(
                Modifier.fillMaxSize().pictureGestures(
                    onTap = { if (problem == null) controls = !controls },
                    onSwipe = {
                        controlsTick++
                        step(it)
                    }
                )
            )
        }
        when {
            touch -> Unit
            channels.isEmpty() -> Column(
                Modifier.fillMaxSize().background(Tv.Scrim),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                EmptyState(
                    title = when {
                        loading -> "Finding your channels"
                        error != null -> "Your channels did not load"
                        else -> "No channels yet"
                    },
                    body = when {
                        loading -> "This takes a few seconds the first time."
                        error != null -> "${error.trim().trimEnd('.')}. Check your login in Settings, Live TV."
                        else -> "Add your TV provider in Settings, Live TV."
                    }
                )
                if (emptyActions) {
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PillButton("Try again", onReload, icon = TvIcons.Replay, modifier = Modifier.focusRequester(emptyAction))
                        PillButton("Settings", onOpenSettings)
                    }
                }
            }
            locked -> Box(Modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    EmptyState(
                        title = "This channel is locked",
                        body = "Press OK to enter the PIN. Up or down picks another channel."
                    )
                    Spacer(Modifier.height(16.dp))
                    PillButton("Enter PIN", onUnlock, icon = TvIcons.Lock)
                }
            }
            player.failed -> Box(Modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (replaying) {
                        EmptyState(
                            title = "The replay did not start",
                            body = "The provider did not send this replay. OK tries again. Back returns to live."
                        )
                    } else if (player.limited) {
                        EmptyState(
                            title = "Too many streams for this provider",
                            body = "Stop a recording or another picture, then OK tries again."
                        )
                    } else {
                        EmptyState(
                            title = "No signal on ${current?.name ?: "this channel"}",
                            body = "The provider is not sending this channel right now. OK tries again. Up or down picks another."
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    PillButton("Try again", { player.retry() }, icon = TvIcons.Replay)
                }
            }
        }

        if (player.buffering && !player.failed && !locked && channels.isNotEmpty() && !showBanner && panel == LivePanel.None && !showControls) {
            Text(
                "Loading",
                style = TvType.SmallStrong,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(if (touch) 16.dp else 40.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Tv.Scrim)
                    .padding(horizontal = 14.dp, vertical = 7.dp)
            )
        }

        if (!touch && replaying && panel == LivePanel.None) {
            Row(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(30.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Tv.Scrim)
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(TvIcons.Replay, contentDescription = null, modifier = Modifier.size(16.dp))
                Text("Replay. Back returns to live.", style = TvType.CaptionStrong)
            }
        }

        if (exitHint) {
            Text(
                "Press Back again to exit",
                style = TvType.SmallStrong,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 28.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Tv.Scrim)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }

        SleepTimer.message?.let { line ->
            Text(
                line,
                style = TvType.Title,
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Tv.Scrim)
                    .padding(horizontal = 18.dp, vertical = 10.dp)
            )
        }

        // Paused, or watching behind live after a pause or a rewind. Sleep has its own line.
        val paused = !player.playing
        if (!touch && SleepTimer.message == null && !replaying && !locked && !player.failed && current != null && panel == LivePanel.None &&
            (paused || (player.behindLive && !player.atLiveEdge()))
        ) {
            Row(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(30.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Tv.Scrim)
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(if (paused) TvIcons.Pause else TvIcons.Replay, contentDescription = null, modifier = Modifier.size(16.dp))
                Text(
                    "${if (paused) "Paused" else "Behind live"}. Left and Right move back and forward. OK for Back to live.",
                    style = TvType.CaptionStrong
                )
            }
        }

        if (touch && !showControls && panel == LivePanel.None && current != null) {
            val status = when {
                replaying -> if (paused) "Replay paused" else "Replay"
                paused -> "Paused"
                player.behindLive && !player.atLiveEdge() -> "Behind live"
                else -> null
            }
            status?.let { TouchStatus(it, Modifier.align(Alignment.TopStart)) }
        }

        // Typed digits, and the channel they match. A number with no channel says so, and nothing tunes.
        if (digits.isNotEmpty() || missed.isNotEmpty()) {
            val match = if (digits.isNotEmpty()) channels.firstOrNull { it.number.toString() == digits } else null
            Column(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(30.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Tv.Scrim)
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.End
            ) {
                Text(digits.ifEmpty { missed }, style = TvType.Display.copy(fontSize = 38.sp), color = Tv.Accent)
                Text(
                    when {
                        digits.isEmpty() -> "No channel $missed"
                        match != null -> match.name
                        else -> "No channel $digits"
                    },
                    style = TvType.Small,
                    color = Tv.Ink2
                )
            }
        }

        AnimatedVisibility(
            visible = showBanner && panel == LivePanel.None && current != null && !showControls,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomStart)
        ) {
            if (current != null) ChannelBanner(current, nn, current.id in favorites, replaying, options.infoTransparency)
        }

        if (!touch && replaying && panel == LivePanel.None) {
            ReplayTransport(
                player = player,
                backSec = options.barBackSec,
                forwardSec = options.barForwardSec,
                onReturnToLive = onReturnToLive,
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }

        fun toggleFavorite(ch: LiveChannel) {
            val adding = ch.id !in favorites
            onToggleFavorite(ch)
            showToast(if (adding) "Added ${ch.name} to favorites" else "Removed ${ch.name} from favorites")
        }

        if (showControls && turn != null && panel == LivePanel.None) {
            fun open(next: LivePanel) {
                controls = false
                showBanner = false
                panel = next
            }
            TouchLiveControls(
                channel = current,
                nn = nn,
                isFavorite = current != null && current.id in favorites,
                replaying = replaying,
                player = player,
                backSec = options.barBackSec,
                forwardSec = options.barForwardSec,
                turn = turn,
                problem = problem,
                actions = LiveTouchActions(
                    back = { touchBack() },
                    step = {
                        controlsTick++
                        step(it)
                    },
                    togglePlay = {
                        controlsTick++
                        player.togglePause()
                    },
                    seekBy = {
                        controlsTick++
                        player.seekBy(it)
                    },
                    backToLive = {
                        controlsTick++
                        if (replaying) onReturnToLive() else player.backToLive()
                    },
                    stay = { controlsTick++ },
                    channels = { open(LivePanel.Channels) },
                    guide = onOpenGuide,
                    favorite = {
                        controlsTick++
                        current?.let { toggleFavorite(it) }
                    },
                    tracks = { open(LivePanel.Tracks) },
                    more = { open(LivePanel.Options) }
                ),
                onCast = if (cast == null) null else ({ open(LivePanel.Cast) })
            )
        }

        // An open panel dims the picture, and a tap beside it closes it.
        if (touch && panel != LivePanel.None) {
            Box(Modifier.fillMaxSize().background(Color(0x73000000)).pictureGestures(onTap = { close() }))
        }

        if (touch && panel == LivePanel.Cast && cast != null) {
            DisposableEffect(cast) {
                cast.search(true)
                onDispose { cast.search(false) }
            }
            val connected = cast.deviceName
            TouchMoreSheet(
                title = if (connected == null) "Cast to a TV" else "Casting to $connected",
                body = if (connected == null && cast.tvs.isEmpty()) {
                    "Looking for TVs. The phone and the TV need to be on the same network."
                } else null,
                items = if (connected != null) {
                    listOf(MoreItem("Stop casting", TvIcons.Close) {
                        close()
                        cast.disconnect()
                    })
                } else {
                    cast.tvs.map { tv ->
                        MoreItem(tv.name, TvIcons.Tv) {
                            close()
                            cast.connect(tv)
                        }
                    }
                },
                onClose = { close() },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }

        if (touch && panel == LivePanel.Options && current != null) {
            val phone = remember(context) { context.activity() }
            fun item(label: String, icon: ImageVector, onClick: () -> Unit) = MoreItem(label, icon) {
                close()
                onClick()
            }
            TouchMoreSheet(
                title = nn?.now?.title ?: current.name,
                body = nn?.now?.desc,
                items = buildList {
                    if (canReplay && current.catchup && !replaying) add(MoreItem("Watch from the start", TvIcons.Replay) { panel = LivePanel.Replay })
                    add(item("Record", TvIcons.Record) {
                        val showing = nn?.now
                        if (showing == null) showToast("There is nothing to record right now") else onRecord(current, showing)
                    })
                    add(item(multiLabel(options.multiviewSlots), TvIcons.Grid, onMultiView))
                    add(item("Last channel", TvIcons.SkipBack, onLastChannel))
                    add(MoreItem("Sleep timer", TvIcons.Sleep, if (options.sleepTimerMinutes <= 0) "Off" else "${options.sleepTimerMinutes} min") { cycleSleep() })
                    if (phone != null && supportsPictureInPicture(phone)) {
                        add(item("Picture in picture", TvIcons.SmallWindow) { enterPictureInPicture(phone) })
                    }
                    add(item("Home", TvIcons.Home) {
                        pipIfHome()
                        onOpenHome()
                    })
                    add(item("Search", TvIcons.Search, onOpenSearch))
                },
                onClose = { close() },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }

        if (!touch && panel == LivePanel.Options && current != null) {
            OptionsBar(
                channel = current,
                nn = nn,
                isFavorite = current.id in favorites,
                canReplay = canReplay && current.catchup,
                replaying = replaying,
                playing = player.playing,
                onGuide = onOpenGuide,
                onHome = {
                    pipIfHome()
                    onOpenHome()
                },
                onSearch = onOpenSearch,
                onChannels = { panel = LivePanel.Channels },
                behind = !replaying && !player.atLiveEdge(),
                onPause = { player.togglePause() },
                onJumpLive = { player.backToLive() },
                onMultiView = onMultiView,
                onRecord = {
                    val showing = nn?.now
                    if (showing == null) showToast("There is nothing to record right now")
                    else onRecord(current, showing)
                },
                onSeek = {
                    player.seekBy(it)
                    bannerTick++
                },
                onReturnToLive = onReturnToLive,
                onFavorite = { toggleFavorite(current) },
                onReplay = { panel = LivePanel.Replay },
                onTracks = { panel = LivePanel.Tracks },
                transparency = options.infoTransparency,
                backSec = options.barBackSec,
                forwardSec = options.barForwardSec,
                multiLabel = multiLabel(options.multiviewSlots),
                sleepLabel = if (options.sleepTimerMinutes <= 0) "Sleep" else "Sleep ${options.sleepTimerMinutes} min",
                onSleep = { cycleSleep() },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }

        AnimatedVisibility(
            visible = panel == LivePanel.Channels,
            enter = slideInHorizontally { -it } + fadeIn(),
            exit = slideOutHorizontally { -it } + fadeOut(),
            modifier = Modifier.align(Alignment.CenterStart)
        ) {
            if (touch) {
                TouchChannelList(
                    channels = channels,
                    currentIndex = index,
                    favorites = favorites,
                    recents = recents,
                    guide = guide,
                    group = group,
                    onGroupChange = onGroupChange,
                    pinnedGroups = pinnedGroups,
                    onTogglePin = onTogglePin,
                    onPick = {
                        close()
                        tune(it)
                    },
                    onClose = { close() }
                )
                return@AnimatedVisibility
            }
            ChannelListPanel(
                channels = channels,
                currentIndex = index,
                favorites = favorites,
                recents = recents,
                guide = guide,
                group = group,
                onGroupChange = onGroupChange,
                pinnedGroups = pinnedGroups,
                onTogglePin = onTogglePin,
                onPick = {
                    close()
                    tune(it)
                },
                onHighlight = { i ->
                    // The current channel needs no preview, so the picture stays on it.
                    onPreview(channels.getOrNull(i)?.id?.takeIf { it != current?.id })
                },
                onClose = { close() }
            )
        }

        if (panel == LivePanel.Replay && current != null) {
            ReplayPanel(
                channel = current,
                now = nn?.now,
                onPick = { p ->
                    close()
                    onReplay(current, p)
                },
                modifier = Modifier.align(Alignment.CenterEnd)
            )
        }

        if (panel == LivePanel.Tracks) {
            TrackPanel(
                player = player.exo,
                resizeMode = player.resizeMode,
                onResize = { player.resizeMode = it },
                onAudioLanguage = { TrackMemory.saveAudio(context, player.exo, it) },
                onCaptions = { enabled, language -> TrackMemory.saveCaptions(context, player.exo, enabled, language) },
                onClose = { close() },
                modifier = Modifier.align(Alignment.CenterEnd)
            )
        }
    }
}

/** The button that opens several channels at once, named after how many the viewer chose. */
private fun multiLabel(slots: Int): String = when (slots.coerceIn(2, 4)) {
    3 -> "Three channels"
    4 -> "Four channels"
    else -> "Two channels"
}

/** Pause and skip for a replay. Left and right on the remote use the skip distances, not these. */
@Composable
private fun ReplayTransport(
    player: LivePlayer,
    backSec: Int,
    forwardSec: Int,
    onReturnToLive: () -> Unit,
    modifier: Modifier = Modifier
) {
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    LaunchedEffect(player) {
        while (true) {
            position = player.exo.currentPosition.coerceAtLeast(0L)
            val reported = player.exo.duration
            duration = if (reported != C.TIME_UNSET && reported > 0L) reported else 0L
            delay(500)
        }
    }
    Column(
        modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE60D0F13))))
            .padding(start = 40.dp, end = 40.dp, top = 28.dp, bottom = 22.dp)
    ) {
        if (duration > 0L) {
            ProgressBar(position.toFloat() / duration, Modifier.fillMaxWidth(), color = Tv.Accent)
            Spacer(Modifier.height(6.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(formatPosition(position), style = TvType.Caption, color = Tv.Ink2)
            Spacer(Modifier.weight(1f))
            Text(if (duration > 0L) formatPosition(duration) else "Replay", style = TvType.Caption, color = Tv.Ink2)
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton(if (player.playing) "Pause" else "Play", { player.togglePause() }, icon = if (player.playing) TvIcons.Pause else TvIcons.Play)
            PillButton("Back $backSec seconds", { player.seekBy(-backSec * 1000L) }, icon = TvIcons.Back)
            PillButton("Forward $forwardSec seconds", { player.seekBy(forwardSec * 1000L) }, icon = TvIcons.Next)
            PillButton("Back to live", onReturnToLive, icon = TvIcons.Replay)
        }
    }
}

/**
 * 0 leaves the panel color unchanged. Higher values let the picture show through the scrim only.
 * Focused buttons keep their own fill, so their text stays readable.
 */
private fun withInfoTransparency(color: Color, transparency: Int): Color {
    if (transparency <= 0) return color
    val keep = 1f - transparency.coerceIn(0, 100) / 100f
    return color.copy(alpha = color.alpha * keep)
}

/** Shown for a few seconds after each channel change. */
@Composable
private fun ChannelBanner(
    channel: LiveChannel,
    nn: NowNext?,
    isFavorite: Boolean,
    replaying: Boolean,
    transparency: Int
) {
    val now = nn?.now
    val touch = LocalTouch.current
    Column(
        Modifier
            .then(if (touch) Modifier.padding(16.dp) else Modifier.padding(start = 40.dp, bottom = if (replaying) 136.dp else 28.dp, end = 40.dp))
            .widthIn(max = 540.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(withInfoTransparency(Tv.Scrim, transparency))
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ChannelLogo(channel, Modifier.size(78.dp, 44.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f, fill = false)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(channel.number.toString(), style = TvType.BodyStrong, color = Tv.Accent)
                    Spacer(Modifier.width(9.dp))
                    Text(channel.name, style = TvType.Title.copy(fontWeight = FontWeight.ExtraBold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (isFavorite) {
                        Spacer(Modifier.width(8.dp))
                        Icon(TvIcons.StarFilled, contentDescription = "Favorite", tint = Tv.Accent, modifier = Modifier.size(16.dp))
                    }
                }
                Spacer(Modifier.height(4.dp))
                if (now != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(now.title, style = TvType.SmallStrong, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        Spacer(Modifier.width(8.dp))
                        ProgressBar(progressOf(now), Modifier.width(80.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(timeLeft(now), style = TvType.Small, color = Tv.Ink2, maxLines = 1)
                    }
                } else {
                    Text("No guide information for this channel", style = TvType.Small, color = Tv.Ink3)
                }
            }
        }
        // The rest names remote keys.
        if (touch) return@Column
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x14FFFFFF)))
        Spacer(Modifier.height(9.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            KeyHint("OK", "More options")
            if (replaying) {
                KeyHint("◀ ▶", "Skip")
                KeyHint("Back", "Live")
            } else {
                KeyHint("◀", "Channel list")
                KeyHint("Back", "Home")
            }
            KeyHint("▲▼", "Change channel")
        }
    }
}

/** Everything you can do while watching, as buttons. Opens with OK. */
@Composable
private fun OptionsBar(
    channel: LiveChannel,
    nn: NowNext?,
    isFavorite: Boolean,
    canReplay: Boolean,
    replaying: Boolean,
    playing: Boolean,
    onGuide: () -> Unit,
    onHome: () -> Unit,
    onSearch: () -> Unit,
    onChannels: () -> Unit,
    onFavorite: () -> Unit,
    onReplay: () -> Unit,
    behind: Boolean,
    onPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onReturnToLive: () -> Unit,
    onJumpLive: () -> Unit,
    onMultiView: () -> Unit,
    onRecord: () -> Unit,
    onTracks: () -> Unit,
    transparency: Int,
    backSec: Int,
    forwardSec: Int,
    multiLabel: String,
    sleepLabel: String,
    onSleep: () -> Unit,
    modifier: Modifier = Modifier
) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { first.requestFocus() }
    }
    val now = nn?.now
    val next = nn?.next
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color.Transparent,
                        withInfoTransparency(Color(0xE60D0F13), transparency),
                        withInfoTransparency(Color(0xF80D0F13), transparency)
                    )
                )
            )
    ) {
        val side = if (maxWidth < 600.dp) 16.dp else 40.dp
        val wide = maxWidth >= 700.dp
        Column(Modifier.trapFocus().padding(start = side, end = side, top = 70.dp, bottom = 26.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ChannelLogo(channel, Modifier.size(78.dp, 44.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(channel.number.toString(), style = TvType.Section, color = Tv.Accent)
                        Spacer(Modifier.width(10.dp))
                        Text(channel.name, style = TvType.Headline.copy(fontSize = 24.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(
                        if (isFavorite) "★ Favorite" else cleanDisplayName(channel.group),
                        style = TvType.SmallStrong,
                        color = if (isFavorite) Tv.Accent else Tv.Ink3,
                        maxLines = 1
                    )
                }
                Clock()
            }
            Spacer(Modifier.height(10.dp))
            if (now != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LivePill()
                    Spacer(Modifier.width(10.dp))
                    Text(now.title, style = TvType.Title.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(formatRange(now), style = TvType.Small, color = Tv.Ink2)
                    Spacer(Modifier.width(10.dp))
                    ProgressBar(progressOf(now), Modifier.width(220.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(timeLeft(now), style = TvType.Small, color = Tv.Ink2)
                    Spacer(Modifier.weight(1f))
                    if (next != null && wide) {
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Next at ${formatTime(next.start)}", style = TvType.Small, color = Tv.Ink2)
                            Text(next.title, style = TvType.BodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 280.dp))
                        }
                    }
                }
                if (now.desc.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(now.desc, style = TvType.Small, color = Tv.Ink2, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 620.dp))
                }
            } else {
                Text("No guide information for this channel", style = TvType.Body, color = Tv.Ink3)
            }
            Spacer(Modifier.height(16.dp))
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PillButton("Guide", onGuide, icon = TvIcons.Guide, modifier = Modifier.focusRequester(first))
                PillButton("Home", onHome, icon = TvIcons.Tv)
                PillButton("Search", onSearch, icon = TvIcons.Search)
                PillButton("Channel list", onChannels, icon = TvIcons.List)
                PillButton(
                    if (isFavorite) "Remove favorite" else "Add to favorites",
                    onFavorite,
                    icon = if (isFavorite) TvIcons.StarFilled else TvIcons.Star
                )
                if (replaying || behind) {
                    PillButton(if (playing) "Pause" else "Play", onPause, icon = if (playing) TvIcons.Pause else TvIcons.Play)
                    PillButton("Back $backSec seconds", { onSeek(-backSec * 1000L) }, icon = TvIcons.Back)
                    PillButton("Forward $forwardSec seconds", { onSeek(forwardSec * 1000L) }, icon = TvIcons.Next)
                    PillButton("Back to live", if (replaying) onReturnToLive else onJumpLive, icon = TvIcons.Replay)
                } else {
                    PillButton(if (playing) "Pause" else "Play", onPause, icon = if (playing) TvIcons.Pause else TvIcons.Play)
                    if (canReplay) PillButton("Watch from the start", onReplay, icon = TvIcons.Replay)
                }
                PillButton("Record", onRecord, icon = TvIcons.Play)
                PillButton(multiLabel, onMultiView, icon = TvIcons.Tv)
                PillButton("Audio and captions", onTracks, icon = TvIcons.Captions)
                PillButton(sleepLabel, onSleep)
            }
        }
    }
}

/**
 * The channel list over the left of the picture. The highlighted channel plays as a preview through
 * [onHighlight]. OK keeps it, and Back returns to the channel that was playing. The category at the top
 * is shared with the guide. Left, or OK on the category, opens the list of categories beside it. The
 * channels follow the highlighted category. OK or Right moves into them, and Back puts the old category back.
 */
@Composable
private fun ChannelListPanel(
    channels: List<LiveChannel>,
    currentIndex: Int,
    favorites: Set<String>,
    recents: List<String>,
    guide: GuideData,
    group: String,
    onGroupChange: (String) -> Unit,
    pinnedGroups: Set<String>,
    onTogglePin: (String) -> Unit,
    onPick: (Int) -> Unit,
    onHighlight: (Int) -> Unit,
    onClose: () -> Unit
) {
    var picking by remember { mutableStateOf(false) }
    // The category showing when the list of categories opened, for Back to return to.
    var groupBefore by remember { mutableStateOf(group) }
    fun openCategories() {
        groupBefore = group
        picking = true
    }
    val groups = remember(channels) { groupsOf(channels) }
    val indexById = remember(channels) { channels.withIndex().associate { it.value.id to it.index } }
    val shown: List<Int> = remember(group, channels, favorites, recents) {
        channelsIn(group, channels, favorites, recents).mapNotNull { indexById[it.id] }
    }
    val listState = rememberLazyListState()
    val start = remember { FocusRequester() }
    val categoryButton = remember { FocusRequester() }
    val startPos = shown.indexOf(currentIndex).coerceAtLeast(0)

    BackHandler(enabled = picking) {
        onGroupChange(groupBefore)
        picking = false
    }

    // Focus lands on the channel playing, or the first in the category, whenever the list is shown.
    LaunchedEffect(group, picking) {
        if (picking) {
            // Browsing categories: show the highlighted one from where focus will land, without taking focus.
            if (shown.isNotEmpty()) listState.scrollToItem((startPos - 3).coerceAtLeast(0))
            return@LaunchedEffect
        }
        if (shown.isEmpty()) {
            withFrameNanos { }
            runCatching { categoryButton.requestFocus() }
            return@LaunchedEffect
        }
        listState.scrollToItem((startPos - 3).coerceAtLeast(0))
        repeat(3) {
            withFrameNanos { }
            if (runCatching { start.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }

    BoxWithConstraints {
        val narrow = maxWidth < 600.dp
        val panelWidth = minOf(340.dp, maxWidth * 0.88f)
        Row {
            if (picking) {
                CategoryPanel(
                    title = "Categories",
                    items = categoryItems(groups, pinnedGroups),
                    selected = group,
                    countOf = { g -> channelsIn(g, channels, favorites, recents).size },
                    onPick = { g ->
                        onGroupChange(g)
                        picking = false
                    },
                    onClose = { picking = false },
                    onHighlight = onGroupChange,
                    pinned = pinnedGroups,
                    onTogglePin = onTogglePin
                )
            }
            if (!picking || !narrow) {
                SidePanel(
                    "Channels",
                    Modifier
                        .width(panelWidth)
                        .onPreviewKeyEvent { ev ->
                            if (ev.type != KeyEventType.KeyDown || picking) return@onPreviewKeyEvent false
                            when (ev.nativeKeyEvent.keyCode) {
                                KeyEvent.KEYCODE_DPAD_LEFT -> { openCategories(); true }
                                KeyEvent.KEYCODE_DPAD_RIGHT -> { onClose(); true }
                                else -> false
                            }
                        }
                ) {
                    Focusable(
                        onClick = { openCategories() },
                        modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 10.dp).fillMaxWidth().height(32.dp).focusRequester(categoryButton),
                        shape = RoundedCornerShape(8.dp),
                        color = Tv.Surface2,
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Row(Modifier.padding(start = 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(group, style = TvType.SmallStrong, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text("${shown.size}", style = TvType.Caption, color = ink3)
                            Spacer(Modifier.width(6.dp))
                            Icon(TvIcons.ChevronDown, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    }
                    if (shown.isEmpty()) {
                        Text(
                            when (group) {
                                GROUP_FAVORITES -> "No favorites yet. Use Add to favorites while watching."
                                GROUP_RECENT -> "Channels you watch show up here."
                                else -> "No channels in this category."
                            },
                            style = TvType.Small,
                            color = Tv.Ink2,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
                        )
                    }
                    LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp)) {
                        itemsIndexed(shown, key = { _, i -> channels[i].id }) { pos, i ->
                            val ch = channels[i]
                            val now = guide.nowNext(ch)?.now
                            Focusable(
                                onClick = { onPick(i) },
                                modifier = (if (pos == startPos) Modifier.focusRequester(start) else Modifier).fillMaxWidth(),
                                shape = RoundedCornerShape(9.dp),
                                onFocus = { focused -> if (focused) onHighlight(i) }
                            ) {
                                Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        ch.number.toString(),
                                        style = TvType.SmallStrong,
                                        color = if (LocalFocused.current) Tv.FocusInk else if (i == currentIndex) Tv.Accent else Tv.Ink3,
                                        modifier = Modifier.width(34.dp),
                                        maxLines = 1
                                    )
                                    ChannelLogo(ch, Modifier.size(52.dp, 30.dp), compact = true)
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(ch.name, style = TvType.BodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(now?.title ?: "No guide information", style = TvType.Caption, color = ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (now != null) {
                                            Spacer(Modifier.height(5.dp))
                                            ProgressBar(progressOf(now), Modifier.widthIn(max = 150.dp).fillMaxWidth(), height = 3.dp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Row(Modifier.padding(horizontal = 24.dp).padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        KeyHint("OK", "Watch")
                        KeyHint("\u25C0", "Categories")
                        KeyHint("\u25B6", "Close")
                    }
                }
            }
        }
    }
}

/** Earlier shows on a channel with catch-up, and the current one from its start. */
@Composable
private fun ReplayPanel(channel: LiveChannel, now: Program?, onPick: (Program) -> Unit, modifier: Modifier = Modifier) {
    // Shows inside the provider's archive window. One day when the provider does not say.
    // Read on a background thread, so opening the replay list does not wait for the database.
    val past by produceState<List<Program>>(emptyList(), channel.id, channel.archiveDays) {
        val day = 24L * 3_600_000L
        val days = if (channel.archiveDays > 0) channel.archiveDays.coerceAtMost(2) else 2
        value = withContext(Dispatchers.IO) { EpgCache.pastPrograms(channel.epgId, days * day, channel.providerName) }
    }
    val items = listOfNotNull(now) + past
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { first.requestFocus() }
    }
    SidePanel("Watch from the start", modifier.width(360.dp).then(if (LocalTouch.current) Modifier.keepTaps() else Modifier)) {
        if (items.isEmpty()) {
            Text(
                "There is nothing to replay on this channel yet.",
                style = TvType.Small,
                color = Tv.Ink2,
                modifier = Modifier.padding(horizontal = 24.dp)
            )
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 12.dp)) {
            itemsIndexed(items, key = { _, p -> p.start }) { i, p ->
                Focusable(
                    onClick = { onPick(p) },
                    modifier = (if (i == 0) Modifier.focusRequester(first) else Modifier).fillMaxWidth(),
                    shape = RoundedCornerShape(9.dp)
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                        Text(p.title, style = TvType.BodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (p == now) "On now. Started at ${formatTime(p.start)}" else "Earlier, ${formatRange(p)}",
                            style = TvType.Caption,
                            color = ink3
                        )
                    }
                }
            }
        }
        Text(
            "About ${if (channel.archiveDays > 0) channel.archiveDays.coerceAtMost(2) else 2} days of ${channel.name} are listed. Rewind on a live channel only reaches the last few minutes.",
            style = TvType.Caption,
            color = Tv.Ink3,
            modifier = Modifier.padding(horizontal = 24.dp).padding(top = 8.dp)
        )
    }
}
