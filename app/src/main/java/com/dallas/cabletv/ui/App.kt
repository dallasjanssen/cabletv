package com.dallas.cabletv.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings as AndroidSettings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.dallas.cabletv.BuildConfig
import com.dallas.cabletv.data.AppUpdater
import com.dallas.cabletv.data.UPDATE_RECHECK_MS
import com.dallas.cabletv.data.UpdateSnooze
import com.dallas.cabletv.data.BackupStore
import com.dallas.cabletv.data.ChannelCache
import com.dallas.cabletv.data.ChannelGroupStore
import com.dallas.cabletv.data.PickUpEntry
import com.dallas.cabletv.data.ProviderNextUp
import com.dallas.cabletv.data.orderNextUp
import com.dallas.cabletv.data.ChannelLink
import com.dallas.cabletv.data.ContinueShare
import com.dallas.cabletv.data.FavoritesShare
import com.dallas.cabletv.data.LastWatchedShare
import com.dallas.cabletv.data.ChannelSource
import com.dallas.cabletv.data.channelCacheKey
import com.dallas.cabletv.data.CrashLog
import com.dallas.cabletv.data.EpgCache
import com.dallas.cabletv.data.HA_PAUSED
import com.dallas.cabletv.data.HA_PLAYING
import com.dallas.cabletv.data.HomeAssistantReporter
import com.dallas.cabletv.data.LineupChanges
import com.dallas.cabletv.data.LineupStore
import com.dallas.cabletv.data.applyLineup
import com.dallas.cabletv.data.describeChannelLink
import com.dallas.cabletv.data.favoriteChannels
import com.dallas.cabletv.data.findLinkedChannel
import com.dallas.cabletv.data.liveNowPlaying
import com.dallas.cabletv.data.normalizeWebhookUrl
import com.dallas.cabletv.data.parseChannelLink
import com.dallas.cabletv.data.tvDeviceName
import com.dallas.cabletv.data.epgAddresses
import com.dallas.cabletv.data.friendlyError
import com.dallas.cabletv.data.guideCacheKey
import com.dallas.cabletv.data.guideRefreshMessage
import com.dallas.cabletv.data.JellyfinClient
import com.dallas.cabletv.data.LiveChannel
import com.dallas.cabletv.data.Profile
import com.dallas.cabletv.data.Program
import com.dallas.cabletv.data.ProfileStore
import com.dallas.cabletv.data.RecordingService
import com.dallas.cabletv.data.RecordingStore
import com.dallas.cabletv.data.Reminder
import com.dallas.cabletv.data.ScheduledRecording
import com.dallas.cabletv.data.Settings
import com.dallas.cabletv.data.SettingsStore
import com.dallas.cabletv.data.StalkerClient
import com.dallas.cabletv.data.StreamCredentials
import com.dallas.cabletv.data.UserStateStore
import com.dallas.cabletv.data.VodItem
import com.dallas.cabletv.data.isFlaggedVod
import com.dallas.cabletv.data.XtreamClient
import com.dallas.cabletv.data.companion.isTelevision
import com.dallas.cabletv.data.proxiedStreamUrl
import com.dallas.cabletv.data.companion.server.AppCompanionBackend
import com.dallas.cabletv.data.companion.server.CompanionHooks
import com.dallas.cabletv.data.companion.server.CompanionPrefs
import com.dallas.cabletv.data.companion.server.CompanionServer
import com.dallas.cabletv.data.companion.server.MainThread
import com.dallas.cabletv.data.companion.server.MessageRouter
import com.dallas.cabletv.data.companion.server.PairedPhone
import com.dallas.cabletv.data.companion.server.PairingManager
import com.dallas.cabletv.data.companion.server.PinGate
import com.dallas.cabletv.data.companion.server.SettingsUpdater
import com.dallas.cabletv.data.PIN_GRACE_10M
import com.dallas.cabletv.data.PIN_GRACE_1H
import com.dallas.cabletv.data.PIN_GRACE_NONE
import com.dallas.cabletv.data.PIN_GRACE_UNTIL_CLEAR
import com.dallas.cabletv.data.PlayerOptionsStore
import com.dallas.cabletv.data.dueReminders
import com.dallas.cabletv.data.pinGraceCovers
import com.dallas.cabletv.data.presentedChannels
import com.dallas.cabletv.data.recordingWindow
import com.dallas.cabletv.data.reminderLeadMs
import com.dallas.cabletv.data.dueSchedule
import com.dallas.cabletv.data.isHidden
import com.dallas.cabletv.data.isLocked
import com.dallas.cabletv.data.m3uCatchupUrl
import com.dallas.cabletv.data.reminderKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/** How often the guide is downloaded again while the app is open. */
private const val GUIDE_REFRESH_MS = 60 * 60 * 1000L

/** How often what is playing is told to Android and Home Assistant again, so a new show is picked up. */
private const val NOW_PLAYING_REFRESH_MS = 20_000L

enum class Screen { Live, Home, Guide, OnDemand, Search, Settings, Welcome, Multi }

/** Which PIN pad, if any, is on screen. */
private enum class PinPurpose { NONE, UNLOCK, SET_NEW, SET_CONFIRM, REMOVE, CONTENT }

private const val PIN_WRONG = "That PIN did not match. Try again. Forgot it? Clearing the app's data in Android settings removes the lock."
private const val PIN_WAIT = "Too many tries. Wait 30 seconds."

private fun Tab.toScreen(): Screen = when (this) {
    Tab.Home -> Screen.Home
    Tab.Guide -> Screen.Guide
    Tab.OnDemand -> Screen.OnDemand
    Tab.Search -> Screen.Search
    Tab.Settings -> Screen.Settings
}

/** The screen's name in the phone companion protocol. */
private fun Screen.companionName(): String = when (this) {
    Screen.Live -> "live"
    Screen.Home -> "home"
    Screen.Guide -> "guide"
    Screen.OnDemand -> "on_demand"
    Screen.Search -> "search"
    Screen.Settings -> "settings"
    Screen.Welcome -> "welcome"
    Screen.Multi -> "multi"
}

/** The activity behind this context, which is the context itself or one it wraps. */
private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/** Hidden filter text as upper-case terms, the form the channel filter uses. */
private fun hiddenTermsOf(raw: String): List<String> = raw.split(',').map { it.trim().uppercase() }.filter { it.isNotEmpty() }

/**
 * The whole app. [link] is a cabletv:// link waiting to be acted on, such as one sent by Home
 * Assistant. It is held until the channel list has loaded, then [onLinkHandled] clears it.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun CableApp(store: SettingsStore, link: String? = null, onLinkHandled: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val openMyTvs = LocalOpenMyTvs.current
    KeyboardMakesRoom()
    var settings by remember { mutableStateOf(store.load()) }
    val playerOptionsStore = remember { PlayerOptionsStore(context) }
    var playerOptions by remember { mutableStateOf(playerOptionsStore.load()) }

    // ------------------------------------------------------------ Profiles
    val profileStore = remember { ProfileStore(context) }
    val lineupStore = remember { LineupStore(context) }
    val channelCache = remember { ChannelCache(context) }
    val backupStore = remember { BackupStore(context, store, profileStore, lineupStore) }
    var profiles by remember { mutableStateOf(profileStore.profiles()) }
    var profileId by remember { mutableStateOf(profileStore.active()) }

    // Read once per launch. The app opens straight into live TV on this profile's last channel.
    val lastChannelId = remember { store.lastChannelId(profileStore.active()) }
    var screen by remember {
        mutableStateOf(
            when {
                !settings.hasLiveSource && !settings.hasJellyfin -> Screen.Welcome
                settings.hasLiveSource && lastChannelId != null && playerOptions.openLastChannel -> Screen.Live
                else -> Screen.Home
            }
        )
    }
    // Picture and guide choices are saved on their own screen, so reload them whenever that screen closes.
    LaunchedEffect(screen) {
        if (screen != Screen.Settings) playerOptions = playerOptionsStore.load()
    }
    // Where a movie page was opened from, so Back returns there.
    var vodOrigin by remember { mutableStateOf(Screen.OnDemand) }
    var settingsPane by remember { mutableStateOf(SettingsPane.Phone) }
    // True when a button asked for that section, so a phone opens it instead of the list of sections.
    var settingsDirect by remember { mutableStateOf(false) }
    // The category picked in the guide or the channel list. Both show the same one.
    // Saved, so the guide and channel list open on the same category after a restart.
    var channelGroup by remember { mutableStateOf(ChannelGroupStore.load(context, GROUP_ALL)) }
    LaunchedEffect(channelGroup) { ChannelGroupStore.save(context, channelGroup) }
    // The search text lives here, not on the Search screen, which leaves composition when Live TV opens.
    var searchQuery by rememberSaveable { mutableStateOf("") }

    // ------------------------------------------------------------ Toasts
    var toast by remember { mutableStateOf<String?>(null) }
    var toastTick by remember { mutableIntStateOf(0) }
    val showToast: (String) -> Unit = {
        toast = it
        toastTick++
    }
    LaunchedEffect(toastTick) {
        if (toast != null) {
            delay(2800)
            toast = null
        }
    }
    var lastCrash by remember { mutableStateOf(CrashLog.read(context)) }
    LaunchedEffect(Unit) {
        if (store.wasReset) {
            showToast("Saved logins could not be read, so they were cleared. Please set up again.")
            delay(3000)
        }
        if (CrashLog.takeNotice(context)) showToast("The app closed unexpectedly last time. Details are in Settings, Updates.")
    }

    // ------------------------------------------------------------ On screen or not
    // Pressing Home on the remote stops the picture and lets go of the provider connection.
    val lifecycle = (context as? ComponentActivity)?.lifecycle
    var foreground by remember { mutableStateOf(lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) != false) }

    // ------------------------------------------------------------ Channels and guide
    var loadedChannels by remember { mutableStateOf<List<LiveChannel>>(emptyList()) }
    var hiddenTerms by remember { mutableStateOf(settings.hiddenTerms) }
    // Movies and shows the PIN was entered for, mapped to when it was entered. Each title unlocks on its own,
    // and a show unlocks as a whole. How long an entry holds follows the "A correct PIN lasts" setting.
    var unlockedTitles by remember { mutableStateOf(mapOf<String, Long>()) }
    var pinUnlockedAt by remember { mutableLongStateOf(0L) }
    var pinUnlockedChannel by remember { mutableStateOf<String?>(null) }
    var pinSet by remember { mutableStateOf(store.hasPin()) }
    var pinPurpose by remember { mutableStateOf(PinPurpose.NONE) }
    var pinError by remember { mutableStateOf<String?>(null) }
    var afterUnlock by remember { mutableStateOf<(() -> Unit)?>(null) }
    // The channel the PIN pad is being asked for, so a correct PIN covers that channel and no other.
    var pinForChannel by remember { mutableStateOf<String?>(null) }
    // The movie or show the PIN pad is being asked for, so a correct PIN unlocks that title only.
    var pinForTitle by remember { mutableStateOf<String?>(null) }
    val channels = remember(loadedChannels, hiddenTerms, playerOptions) {
        presentedChannels(loadedChannels, hiddenTerms, playerOptions)
    }
    // Starts true so a cold start says "Finding your channels" until the saved list or a download answers,
    // instead of "No channels yet" while the saved list is still being read.
    var channelsLoading by remember { mutableStateOf(true) }
    var channelError by remember { mutableStateOf<String?>(null) }
    var channelReload by remember { mutableIntStateOf(0) }
    // The channel the viewer chose, by id, so a change to the list never swaps it for another one.
    var currentChannelId by remember { mutableStateOf(lastChannelId) }
    // The channel watched before the current one, and the current one once it has been on a moment.
    var priorChannelId by remember { mutableStateOf<String?>(null) }
    var watchedId by remember { mutableStateOf<String?>(null) }
    // The channel the open channel list highlights. It plays as a preview until OK keeps it or the list closes.
    var previewId by remember { mutableStateOf<String?>(null) }

    val xtream = remember(settings.xtreamServer, settings.xtreamUser, settings.xtreamPass) {
        if (settings.hasXtream) XtreamClient(settings.xtreamServer, settings.xtreamUser, settings.xtreamPass) else null
    }
    val stalker = remember(settings.stalkerUrl, settings.stalkerMac) {
        if (settings.hasStalker) StalkerClient(settings.stalkerUrl, settings.stalkerMac) else null
    }
    val guide = remember { GuideData(scope) }
    SideEffect {
        guide.epg = xtream
        guide.stalker = stalker
    }

    // Reload the channel list only when the live login changes. Hiding channels does not reload.
    // Each source loads on its own, so one that fails does not hide the channels of the others.
    // A saved, synced or restored lineup reloads the channels, so the new numbers show at once.
    val lineupRevision by LineupChanges.revision.collectAsState()
    LaunchedEffect(settings.xtreamServer, settings.xtreamUser, settings.xtreamPass, settings.m3uUrl, settings.stalkerUrl, settings.stalkerMac, channelReload, lineupRevision) {
        channelError = null
        val s = settings
        if (!s.hasLiveSource) {
            loadedChannels = emptyList()
            channelsLoading = false
            withContext(Dispatchers.IO) { runCatching { channelCache.clear() } }
            return@LaunchedEffect
        }
        // The last complete list shows at once, so the start does not wait on the provider.
        // The download then replaces it. A failed download keeps the saved list on screen.
        val key = channelCacheKey(s.xtreamServer, s.xtreamUser, s.xtreamPass, s.m3uUrl, s.stalkerUrl, s.stalkerMac)
        val saved = withContext(Dispatchers.IO) {
            runCatching { channelCache.load(key)?.let { applyLineup(it, lineupStore.load()) } }.getOrNull()
        }
        val cached = saved != null
        loadedChannels = saved ?: emptyList()
        channelsLoading = !cached
        val fresh = withContext(Dispatchers.IO) {
            runCatching { ChannelSource.loadReport(s) }
                .onSuccess { report ->
                    // Only a complete download replaces the saved list. A partial one still shows, but is not kept.
                    if (report.problems.isEmpty()) channelCache.save(key, report.channels)
                }
        }
        val lineup = withContext(Dispatchers.IO) { lineupStore.load() }
        fresh.map { it.copy(channels = applyLineup(it.channels, lineup)) }
            .onSuccess { report ->
                val problems = report.problems.joinToString(" ")
                if (report.channels.isEmpty()) {
                    if (!cached && problems.isNotBlank()) channelError = problems
                    else if (cached && problems.isNotBlank()) showToast(problems)
                } else {
                    loadedChannels = report.channels
                    if (problems.isNotBlank()) showToast(problems)
                }
            }
            .onFailure { if (cached) showToast(friendlyError(it)) else channelError = friendlyError(it) }
        channelsLoading = false
    }

    // The full schedule is downloaded now, again when asked, and then hourly. A copy is kept on the
    // device, so the next start shows listings straight away.
    var guideReload by remember { mutableIntStateOf(0) }
    var guideReloadSeen by remember { mutableIntStateOf(0) }
    var guideRefreshing by remember { mutableStateOf(false) }
    fun refreshGuide() {
        if (!settings.hasLiveSource) {
            showToast("Add a live TV login before refreshing the guide")
            return
        }
        if (!guideRefreshing) guideReload++
    }
    LaunchedEffect(settings.xtreamServer, settings.xtreamUser, settings.xtreamPass, settings.m3uUrl, settings.epgUrl, settings.stalkerUrl, settings.stalkerMac, guideReload) {
        val s = settings
        // Only the refresh the viewer asked for reports back. A settings change reloads quietly.
        var manual = guideReload != guideReloadSeen
        guideReloadSeen = guideReload
        var announced = false
        if (!s.hasLiveSource) {
            guideRefreshing = false
            // No live login, so the saved listings belong to nobody.
            withContext(Dispatchers.IO) { runCatching { EpgCache.clear() } }
            return@LaunchedEffect
        }
        val key = guideCacheKey(s)
        // The saved copy shows straight away. When it is less than an hour old, the next download
        // waits until it is an hour old, as if the app had stayed open.
        if (!manual) {
            val savedAt = withContext(Dispatchers.IO) { runCatching { EpgCache.savedAt(key) }.getOrNull() }
            if (savedAt != null) {
                guide.scheduleUpdated()
                val age = System.currentTimeMillis() - savedAt
                if (age in 0 until GUIDE_REFRESH_MS) delay(GUIDE_REFRESH_MS - age)
            }
        }
        while (s.hasLiveSource) {
            guideRefreshing = true
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val urls = ChannelSource.guideUrls(s)
                    // The database keeps the listings, and only records the save time when at least one guide loaded in full.
                    // A refresh the viewer asked for, including the one in Settings, is not skipped for being recent.
                    val failed = if (urls.isEmpty()) {
                        emptyList()
                    } else {
                        if (manual) EpgCache.noteManualRefresh()
                        EpgCache.refreshAll(urls, key)
                    }
                    urls.size to failed
                }
            }
            guideRefreshing = false
            outcome.onSuccess { (attempted, failed) ->
                guide.clearShort()
                guide.scheduleUpdated()
                val typed = epgAddresses(s.epgUrl)
                if (!announced && typed.isNotEmpty() && failed.any { it in typed }) {
                    announced = true
                    showToast("The guide link did not load. Check Guide URL in Settings, Live TV.")
                }
                if (!announced && manual) {
                    announced = true
                    showToast(guideRefreshMessage(attempted, failed.size, s.hasStalker))
                }
            }.onFailure {
                if (!announced && manual) {
                    announced = true
                    showToast("The guide did not load. ${friendlyError(it)}")
                }
            }
            manual = false
            delay(GUIDE_REFRESH_MS)
        }
    }

    // The list can change under the viewer: a hidden group, another profile, a reload. The channel is
    // followed by id. When it has left the list, the one now in its place plays, but it is not saved
    // as the last channel until it has played for a while.
    val seenIndex = remember { intArrayOf(0) }
    val foundIndex = remember(channels, currentChannelId) {
        currentChannelId?.let { id -> channels.indexOfFirst { it.id == id } } ?: -1
    }
    val chosen = foundIndex >= 0
    val index = if (chosen) foundIndex else seenIndex[0].coerceIn(0, (channels.size - 1).coerceAtLeast(0))
    SideEffect { if (foundIndex >= 0) seenIndex[0] = foundIndex }
    val current = channels.getOrNull(index)
    // The picture: the highlighted channel while the list previews one, otherwise the channel chosen.
    // The chosen channel alone still drives recents, the last channel and the watched logic.
    val shownChannel = previewId?.let { id -> channels.firstOrNull { it.id == id } } ?: current
    val currentId by rememberUpdatedState(current?.id)

    // A channel counts as watched after about a second and a half, like a cable box, so Last
    // returns to the one you were watching and not to one you flipped past.
    LaunchedEffect(current?.id) {
        val id = current?.id ?: return@LaunchedEffect
        delay(1500)
        if (id != watchedId) {
            priorChannelId = watchedId
            watchedId = id
        }
    }

    // ------------------------------------------------------------ Profile state
    val userState = remember(profileId) { UserStateStore(context, profileId) }
    var favorites by remember(userState) { mutableStateOf(userState.favorites()) }
    var recents by remember(userState) { mutableStateOf(userState.recents()) }
    var pinnedGroups by remember(userState) { mutableStateOf(userState.pinnedCategories()) }
    val togglePin: (String) -> Unit = { group ->
        userState.togglePinnedCategory(group)
        pinnedGroups = userState.pinnedCategories()
    }
    val toggleFavorite: (LiveChannel) -> Unit = { ch ->
        userState.toggleFavorite(ch.id)
        favorites = userState.favorites()
    }
    // The Lounge home screen shows these favorites. Only ids, numbers, names and logos are shared, and
    // an empty channel list (still loading) never replaces the last saved copy.
    LaunchedEffect(channels, favorites) {
        if (channels.isEmpty()) return@LaunchedEffect
        val shared = FavoritesShare.build(channels, favorites)
        withContext(Dispatchers.IO) { runCatching { FavoritesShare.save(context, shared) } }
    }
    val profileName = profiles.firstOrNull { it.id == profileId }?.name ?: "Main"
    var showProfiles by remember { mutableStateOf(false) }
    fun switchProfile(id: String) {
        profileStore.setActive(id)
        if (id != profileId) {
            // Each profile returns to its own last channel, and does not take over the one playing now.
            store.lastChannelId(id)?.let { currentChannelId = it }
            priorChannelId = null
            watchedId = null
        }
        profileId = id
        unlockedTitles = emptyMap()
        pinUnlockedAt = 0L
        pinUnlockedChannel = null
    }
    LaunchedEffect(userState, settings.hiddenFilters) {
        val raw = userState.hiddenFilters() ?: settings.hiddenFilters
        hiddenTerms = raw.split(',').map { it.trim().uppercase() }.filter { it.isNotEmpty() }
    }
    var jfOverride by remember(profileId) { mutableStateOf(store.profileJellyfin(profileId)) }
    val jellyfinToken = jfOverride?.first ?: settings.jellyfinToken
    val jellyfinUserId = jfOverride?.second ?: settings.jellyfinUserId

    // ------------------------------------------------------------ Live player
    val live = remember { LivePlayer(context) }
    DisposableEffect(Unit) { onDispose { live.release() } }
    // Casting from the phone. A TV never casts, so it does not start Google's library.
    val cast = remember { if (isTelevision(context)) null else CastController.create(context) }
    DisposableEffect(Unit) { onDispose { cast?.release() } }
    val casting = cast?.deviceName != null
    // Tells Google Home, the Google TV Now Playing panel and the Assistant what is on. Released
    // before the player, because effects are disposed in reverse order.
    val nowPlaying = remember { NowPlayingSession(context, "live", live.exo) }
    DisposableEffect(Unit) { onDispose { nowPlaying.release() } }
    // Buffer, decoders, the user agent, and audio offset are fixed when the player is built.
    // Leaving Settings reloads the saved choices, and a change starts the current stream again.
    LaunchedEffect(playerOptions.engineSignature()) {
        val retired = live.replaceEngine() ?: return@LaunchedEffect
        nowPlaying.attach(live.exo)
        try {
            withFrameNanos { }
        } finally {
            retired.release()
        }
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> { foreground = true }
                Lifecycle.Event.ON_STOP -> {
                    foreground = false
                    live.stop()
                    // Screens do not redraw while the app is off screen, so this is done here and not in an effect.
                    nowPlaying.show(null)
                    HomeAssistantReporter.clearAll()
                }
                else -> Unit
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    var replayUrl by remember { mutableStateOf<String?>(null) }
    var replayChannelId by remember { mutableStateOf<String?>(null) }
    // The show being replayed, so Google Home and Home Assistant name it. Only read while a replay plays.
    var replayProgram by remember { mutableStateOf<Program?>(null) }
    // A replay belongs to its channel. If the list moves to another channel, the replay is dropped.
    // A preview of another channel plays live, so the replay waits until the list closes.
    val replay = replayUrl?.takeIf { replayChannelId == current?.id && previewId == null }
    var previewBounds by remember { mutableStateOf<Rect?>(null) }
    // The channel keeps playing behind Home and in the guide's preview. Elsewhere it stops, so a
    // provider that allows one stream at a time can play movies.
    val liveActive = settings.hasLiveSource && screen in setOf(Screen.Live, Screen.Home, Screen.Guide)

    // True when a channel needs the PIN and it has not been entered yet.
    fun lockedNow(ch: LiveChannel): Boolean {
        val byGroup = isLocked(ch.providerName, ch.group, settings.lockedTerms, pinSet)
        val byChannel = pinSet && ch.id in playerOptions.blockedIds
        if (!byGroup && !byChannel) return false
        // "Every time": a correct PIN covers only the channel it was typed for, until the viewer moves on.
        if (playerOptions.pinGrace == PIN_GRACE_NONE) return !(pinUnlockedAt > 0L && pinUnlockedChannel == ch.id)
        if (pinGraceCovers(playerOptions.pinGrace, pinUnlockedAt, System.currentTimeMillis(), pinUnlockedChannel, ch.id)) {
            return false
        }
        return true
    }

    // A movie unlocks by its own source and id. A show, and every episode of it, unlocks together under the
    // show's id, so one PIN opens the whole show for the session.
    fun vodKey(item: VodItem): String {
        val show = if (item.type == "Series") item.id else item.seriesId
        return if (!show.isNullOrEmpty()) "${item.source}:show:$show" else "${item.source}:${item.id}"
    }

    // How long a movie or show PIN holds, from when it was entered. "Every time" holds until the viewer leaves
    // the title screens, which go() handles, so here it simply holds.
    fun vodPinCovers(enteredAt: Long, nowMs: Long): Boolean = when (playerOptions.pinGrace) {
        PIN_GRACE_10M -> nowMs - enteredAt < 10 * 60_000L
        PIN_GRACE_1H -> nowMs - enteredAt < 60 * 60_000L
        else -> true
    }

    // A title asks for the PIN when it is flagged (see isFlaggedVod: its own name, its category, an adult
    // category, or the show it belongs to) and no PIN covering it has been entered. The same check drives the
    // artwork blur, so a blurred title always asks first.
    fun vodLocked(item: VodItem): Boolean {
        val enteredAt = unlockedTitles[vodKey(item)]
        if (enteredAt != null && vodPinCovers(enteredAt, System.currentTimeMillis())) return false
        return isFlaggedVod(item, settings.lockedTerms, pinSet)
    }

    // Artwork is blurred exactly where vodLocked asks for the PIN. Read by the tiles and heroes.
    val artBlur: (VodItem) -> Boolean = remember(pinSet, unlockedTitles, settings.lockedFilters, playerOptions.pinGrace) {
        val check: (VodItem) -> Boolean = { item -> vodLocked(item) }
        check
    }

    fun askContentPin(then: (() -> Unit)?, forChannelId: String? = null, forTitle: String? = null) {
        afterUnlock = then
        pinForChannel = forChannelId
        pinForTitle = forTitle
        pinError = null
        pinPurpose = PinPurpose.CONTENT
    }

    // A locked channel does not play. Live TV says so and OK asks for the PIN; other screens stay as they are.
    val channelLocked = shownChannel != null && lockedNow(shownChannel)
    val playUrl = if (channelLocked) null else replay ?: shownChannel?.streamUrl
    // The Stalker channel whose failure was already announced, so retries do not repeat the toast.
    var stalkerToastFor by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(playUrl, liveActive, foreground, shownChannel?.origin, live.reloadRequests, casting) {
        // While casting the TV plays the stream, so the phone lets go of the provider connection.
        if (!liveActive || !foreground || playUrl == null || casting) {
            live.stop()
            return@LaunchedEffect
        }
        // A short wait means holding a key only loads the channel you stop on. Moving through the
        // channel list restarts this wait, so only the channel the highlight rests on is loaded.
        delay(playerOptions.zapDelayMs.coerceIn(0, 5_000).toLong())
        val ch = shownChannel
        if (replay == null && ch?.origin == "stalker") {
            // The portal gives each channel a fresh address. The old channel stops meanwhile, so it
            // never plays under this channel's name.
            val portal = stalker
            live.resolving()
            val url = if (portal == null) null
            else withContext(Dispatchers.IO) { runCatching { portal.resolveLink(ch.streamUrl) }.getOrNull() }
            if (url == null) {
                live.fail()
                // The no signal screen tries again every so often. The toast is only shown once per channel.
                if (stalkerToastFor != ch.id) {
                    stalkerToastFor = ch.id
                    showToast("That channel did not start")
                }
            } else {
                stalkerToastFor = null
                live.play(url)
            }
        } else {
            live.play(playUrl, if (replay == null) ch?.fallbackStreamUrl else null, replay = replay != null)
        }
    }

    // The TV follows the chosen channel, not one the channel list is only previewing. It keeps playing
    // while the phone is locked or in another app.
    val castLocked = current != null && lockedNow(current)
    val castReplay = replayUrl?.takeIf { replayChannelId == current?.id }
    val castUrl = if (castLocked) null else castReplay ?: current?.streamUrl
    LaunchedEffect(cast?.deviceName, current?.id, castUrl, liveActive) {
        val tv = cast ?: return@LaunchedEffect
        if (tv.deviceName == null) return@LaunchedEffect
        val ch = current
        if (!liveActive || ch == null || castUrl == null) {
            tv.stopLive()
            return@LaunchedEffect
        }
        delay(playerOptions.zapDelayMs.coerceIn(0, 5_000).toLong())
        val address = if (castReplay == null && ch.origin == "stalker") {
            val portal = stalker
            if (portal == null) null
            else withContext(Dispatchers.IO) { runCatching { portal.resolveLink(ch.streamUrl) }.getOrNull() }
        } else {
            castUrl
        }
        if (address == null) {
            tv.stopLive()
            showToast("That channel did not start")
            return@LaunchedEffect
        }
        tv.play(proxiedStreamUrl(address, playerOptions.udpProxy), ch.name, guide.nowNext(ch)?.now?.title, ch.logo)
    }

    fun returnToLive(message: String) {
        replayUrl = null
        showToast(message)
    }

    // A replay that plays to its end returns to the live channel.
    LaunchedEffect(live.replayEnds) {
        if (live.replayEnds > 0 && replayUrl != null) returnToLive("Replay finished")
    }

    // Remember the channel on screen, so the next launch returns to it and it joins Recently watched.
    LaunchedEffect(current?.id, chosen, profileId) {
        val ch = current ?: return@LaunchedEffect
        if (!chosen) return@LaunchedEffect
        delay(600)
        store.saveLastChannelId(profileId, ch.id)
        // Lounge's "Watch live TV" tile reads this while Cable TV is closed. Only shared fields, never a stream address.
        val shared = LastWatchedShare.build(ch)
        withContext(Dispatchers.IO) { runCatching { LastWatchedShare.save(context, shared) } }
        userState.addRecent(ch.id)
        recents = userState.recents()
    }
    // The channel standing in for one that left the list becomes the chosen one once it has played a while.
    LaunchedEffect(current?.id, chosen, liveActive, foreground, channelLocked) {
        val ch = current ?: return@LaunchedEffect
        if (chosen || !liveActive || !foreground || channelLocked) return@LaunchedEffect
        delay(10_000)
        currentChannelId = ch.id
    }
    lateinit var open: (Screen) -> Unit

    fun applyTune(ch: LiveChannel) {
        // "Every time" lets a PIN cover only the channel it was typed for. Moving to another channel ends it.
        if (playerOptions.pinGrace == PIN_GRACE_NONE && pinUnlockedChannel != ch.id) {
            pinUnlockedAt = 0L
            pinUnlockedChannel = null
        }
        currentChannelId = ch.id
        previewId = null
        replayUrl = null
    }

    // A direct choice: a number, the channel list, the guide, search or Home. A locked channel asks for the PIN.
    fun tuneTo(ch: LiveChannel) {
        if (channels.none { it.id == ch.id }) {
            replayUrl = null
            return
        }
        if (lockedNow(ch)) {
            askContentPin({ applyTune(ch) }, ch.id)
            return
        }
        applyTune(ch)
    }

    // Up and down, and CH+ and CH-, skip locked channels until the PIN has been entered.
    fun stepChannel(delta: Int) {
        if (channels.isEmpty()) return
        val size = channels.size
        for (step in 1..size) {
            val ch = channels[(index + delta * step).mod(size)]
            if (!lockedNow(ch)) {
                if (ch.id != current?.id) applyTune(ch)
                return
            }
        }
        // Every channel is locked.
        tuneTo(channels[(index + delta).mod(size)])
    }

    fun tuneToPrevious() {
        val now = current?.id
        val target = if (watchedId != null && watchedId != now) watchedId else priorChannelId
        val ch = target?.let { id -> channels.firstOrNull { it.id == id } }
        if (ch == null || ch.id == now) showToast("No previous channel") else tuneTo(ch)
    }

    // ------------------------------------------------------------ Now playing
    // Google Home, the Google TV Now Playing panel and Home Assistant hear about the channel while it
    // plays, behind Home and in the guide too. Next and previous on a phone or the Assistant change channel.
    SideEffect {
        nowPlaying.onNext = { stepChannel(1) }
        nowPlaying.onPrevious = { stepChannel(-1) }
    }
    val showingLive = liveActive && foreground && playUrl != null && shownChannel != null
    LaunchedEffect(showingLive, shownChannel?.id, replay, live.playing) {
        val ch = shownChannel?.takeIf { showingLive }
        if (ch == null) {
            nowPlaying.show(null)
            HomeAssistantReporter.clear("live")
            return@LaunchedEffect
        }
        val replayed = replayProgram.takeIf { replay != null }
        // Again every so often, so the next show is picked up when it starts.
        while (true) {
            val info = liveNowPlaying(ch, guide.peekNow(ch), replayed)
            nowPlaying.show(info)
            HomeAssistantReporter.report("live", if (live.playing) HA_PLAYING else HA_PAUSED, info)
            delay(NOW_PLAYING_REFRESH_MS)
        }
    }
    LaunchedEffect(settings.homeAssistantWebhook) {
        HomeAssistantReporter.configure(settings.homeAssistantWebhook, tvDeviceName(context))
    }
    // Home Assistant lists the favorites of every profile on this TV, and combines them with the
    // other TVs' favorites. Sent once the channels load and again whenever a favorite changes.
    LaunchedEffect(channels, favorites, profiles, channelsLoading) {
        if (channelsLoading || channels.isEmpty()) return@LaunchedEffect
        val ids = withContext(Dispatchers.IO) {
            profiles.flatMap { p -> runCatching { UserStateStore(context, p.id).favorites() }.getOrDefault(emptySet()) }.toSet()
        }
        HomeAssistantReporter.reportFavorites(favoriteChannels(channels, ids))
    }

    fun startReplay(ch: LiveChannel, program: Program) {
        if (!ch.catchup || ch.origin == "stalker") {
            showToast("${program.title} is not available to replay")
            return
        }
        if (lockedNow(ch)) {
            askContentPin({ startReplay(ch, program) }, ch.id)
            return
        }
        fun begin(url: String) {
            if (current?.id != ch.id) tuneTo(ch)
            replayUrl = url
            replayChannelId = ch.id
            replayProgram = program
            open(Screen.Live)
            showToast("Playing ${program.title} from the start")
        }
        val client = xtream
        if (ch.origin != "xtream" || client == null) {
            val local = m3uCatchupUrl(ch.streamUrl, ch.catchupType, ch.catchupSource, program.start, program.end)
            if (local == null) showToast("${program.title} is not available to replay") else begin(local)
            return
        }
        if (current?.id != ch.id) tuneTo(ch)
        open(Screen.Live)
        scope.launch {
            val url = withContext(Dispatchers.IO) {
                runCatching { client.resolveTimeshiftUrl(ch.id, program.start, program.end) }.getOrNull()
            }
            when {
                url == null -> showToast("${program.title} is not available to replay")
                currentId == ch.id -> {
                    replayUrl = url
                    replayChannelId = ch.id
                    replayProgram = program
                    showToast("Playing ${program.title} from the start")
                }
            }
        }
    }

    fun remind(ch: LiveChannel, program: Program) {
        val added = userState.toggleReminder(Reminder(ch.id, ch.name, program.title, program.start))
        showToast(if (added) "Reminder set for ${program.title}" else "Reminder removed")
    }

    fun record(ch: LiveChannel, program: Program) {
        if (lockedNow(ch)) {
            askContentPin({ record(ch, program) }, ch.id)
            return
        }
        if (ch.origin == "stalker") {
            showToast("Recording is not available for this portal")
            return
        }
        if (RecordingService.isBusy()) {
            showToast("A recording is already running. Stop it in Settings, Recordings.")
            return
        }
        val id = "${ch.id.hashCode()}-${program.start}"
        val storeFiles = RecordingStore(context.filesDir)
        // The window with the early and late padding. The provider's timeshift address must cover this
        // window, not only the programme, or the padding is cut off.
        val (start, end) = recordingWindow(program.start, program.end, playerOptions.recordPadStartMin, playerOptions.recordPadEndMin)
        fun startWith(url: String) {
            val nowMs = System.currentTimeMillis()
            if (start > nowMs + 20_000) {
                storeFiles.addSchedule(ScheduledRecording(id, ch.id, ch.name, program.title, url, start, end))
                showToast("Will record ${program.title}. Leave the app open until it starts. This uses another connection.")
            } else if (RecordingService.start(context, id, url, program.title, ch.name, end)) {
                showToast("Recording ${program.title}. This uses another connection.")
            } else {
                showToast("The recording could not start. Check free space.")
            }
        }
        val client = xtream
        if (ch.origin == "xtream" && client != null && ch.catchup) {
            scope.launch {
                val url = withContext(Dispatchers.IO) {
                    runCatching { client.resolveTimeshiftUrl(ch.id, start, end) }.getOrNull()
                } ?: ch.streamUrl
                startWith(url)
            }
            return
        }
        val local = if (ch.catchup) m3uCatchupUrl(ch.streamUrl, ch.catchupType, ch.catchupSource, start, end) else null
        startWith(local ?: ch.streamUrl)
    }

    // ------------------------------------------------------------ Movies and shows
    var shelvesTick by remember { mutableIntStateOf(0) }
    var providerVod by remember { mutableStateOf<Pair<List<VodItem>, List<VodItem>>>(emptyList<VodItem>() to emptyList()) }
    var providerError by remember { mutableStateOf<String?>(null) }
    var providerLoading by remember { mutableStateOf(false) }
    LaunchedEffect(settings.xtreamServer, settings.xtreamUser, settings.xtreamPass) {
        providerVod = emptyList<VodItem>() to emptyList()
        providerError = null
        val xt = xtream
        if (xt == null) {
            providerLoading = false
            return@LaunchedEffect
        }
        providerLoading = true
        // After the channel list, so a login that allows one connection never gets two big requests at once.
        snapshotFlow { channelsLoading }.first { !it }
        // Movies and shows load separately, so a panel without shows still lists its movies.
        val movies = withContext(Dispatchers.IO) { runCatching { xt.vodMovies(1500) } }
        val series = withContext(Dispatchers.IO) { runCatching { xt.vodSeries(800) } }
        providerVod = movies.getOrDefault(emptyList()) to series.getOrDefault(emptyList())
        val failure = movies.exceptionOrNull()
        if (failure != null && series.isFailure) providerError = friendlyError(failure)
        providerLoading = false
    }
    var jellyfinShelves by remember { mutableStateOf(Triple(emptyList<VodItem>(), emptyList<VodItem>(), emptyList<VodItem>())) }
    var jellyfinBrowse by remember { mutableStateOf<Pair<List<VodItem>, List<VodItem>>>(emptyList<VodItem>() to emptyList()) }
    var jellyfinError by remember { mutableStateOf<String?>(null) }
    var jellyfinLoading by remember { mutableStateOf(false) }
    LaunchedEffect(settings.jellyfinServer, jellyfinToken, jellyfinUserId, settings.jellyfinNextUpDays, shelvesTick) {
        jellyfinError = null
        if (settings.jellyfinServer.isBlank() || jellyfinToken.isBlank() || jellyfinUserId.isBlank()) {
            jellyfinShelves = Triple(emptyList(), emptyList(), emptyList())
            jellyfinBrowse = emptyList<VodItem>() to emptyList()
            return@LaunchedEffect
        }
        val jf = JellyfinClient(settings.jellyfinServer, jellyfinToken, jellyfinUserId)
        jellyfinLoading = true
        withContext(Dispatchers.IO) {
            runCatching {
                val cont = jf.continueWatching()
                // Next Up is extra. If the server cannot answer it, Home still shows everything else.
                val nextUp = runCatching { jf.nextUp(cutoffDays = settings.jellyfinNextUpDays) }.getOrDefault(emptyList())
                val recent = jf.recentlyAdded(40)
                val movies = runCatching { jf.browse("Movie") }.getOrDefault(emptyList())
                val shows = runCatching { jf.browse("Series") }.getOrDefault(emptyList())
                Triple(cont, recent, nextUp) to (movies to shows)
            }
        }
            .onSuccess {
                jellyfinShelves = it.first
                jellyfinBrowse = it.second
                // The Lounge home screen shows Continue Watching too. Let it know the list moved on.
                runCatching { ContinueShare.invalidate(context) }
            }
            .onFailure { jellyfinError = friendlyError(it) }
        jellyfinLoading = false
    }
    // Resume entries keep no logins. They get them back from here, so this is set before they are read.
    val credentials = StreamCredentials(settings.xtreamUser, settings.xtreamPass, jellyfinToken)
    userState.credentials = credentials
    val localResume = remember(userState, shelvesTick, credentials) { userState.continueWatching().map { it.first } }
    val seriesProgress = remember(userState, shelvesTick) { userState.seriesProgress() }
    // Next Up for shows watched through the IPTV provider. Their episode lists come from the provider.
    var providerNext by remember { mutableStateOf<List<PickUpEntry>>(emptyList()) }
    LaunchedEffect(settings.xtreamServer, settings.xtreamUser, shelvesTick) {
        providerNext = withContext(Dispatchers.IO) { runCatching { ProviderNextUp.next(context, seriesProgress) }.getOrDefault(emptyList()) }
        runCatching { ContinueShare.invalidate(context) }
    }
    val shelves = VodShelves(
        continueWatching = (localResume + jellyfinShelves.first).distinctBy { it.source + ":" + it.id },
        nextUp = orderNextUp(jellyfinShelves.third, providerNext, seriesProgress),
        recent = jellyfinShelves.second,
        movies = (providerVod.first + jellyfinBrowse.first).distinctBy { it.source + ":" + it.id },
        series = (providerVod.second + jellyfinBrowse.second).distinctBy { it.source + ":" + it.id },
        loading = providerLoading || jellyfinLoading,
        error = jellyfinError ?: providerError
    )
    // Movie and show categories, offered in the parental lock next to the live groups.
    val vodCategories by remember {
        derivedStateOf {
            (providerVod.first + providerVod.second + jellyfinBrowse.first + jellyfinBrowse.second)
                .map { it.category.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .sortedBy { it.lowercase() }
        }
    }
    val jellyfinSignedIn = settings.jellyfinServer.isNotBlank() && jellyfinToken.isNotBlank() && jellyfinUserId.isNotBlank()
    var pendingVod by remember { mutableStateOf<VodItem?>(null) }

    // ------------------------------------------------------------ Updates
    var update by remember { mutableStateOf<AppUpdater.Release?>(null) }
    var updateMessage by remember { mutableStateOf<String?>(null) }
    // Checking and installing have their own flags. A check that finishes during a download must
    // not re-enable Install, or a second press would start a second download over the first.
    var updateChecking by remember { mutableStateOf(false) }
    var updateInstalling by remember { mutableStateOf(false) }
    // The build waiting for the install permission. Android sends the person to a settings screen
    // for that, and the install continues when they come back.
    var pendingInstall by remember { mutableStateOf<AppUpdater.Release?>(null) }
    // A build found when the app opened, offered on screen until Install or Later.
    var updatePrompt by remember { mutableStateOf<AppUpdater.Release?>(null) }

    // Asks GitHub for a newer build. A manual check always reports back. An automatic one stays
    // quiet unless it finds a build, which it offers on screen.
    fun checkForUpdate(manual: Boolean) {
        // A debug build is signed with another key, so Android would refuse a release over it.
        if (BuildConfig.DEBUG) {
            if (manual) updateMessage = "This is a debug build. Install the release build once to get updates."
            return
        }
        updateChecking = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { AppUpdater.latest(BuildConfig.VERSION_CODE) } }
            updateChecking = false
            result
                .onSuccess { found ->
                    // A check that runs while a download is going keeps the build being installed.
                    if (!updateInstalling) update = found
                    if (found != null && !manual && !UpdateSnooze.shared.active(SystemClock.elapsedRealtime())) updatePrompt = found
                    updateMessage = when {
                        found != null -> null
                        manual -> "You have the latest build."
                        else -> null
                    }
                }
                .onFailure { if (manual) updateMessage = "The update check did not work. ${friendlyError(it)}" }
        }
    }

    // Downloads the build and opens the system installer. Android asks the person to confirm.
    // [onOpened] runs once the installer is on screen.
    fun installUpdate(release: AppUpdater.Release, onOpened: () -> Unit = {}) {
        // One download at a time. A press while one is running does nothing.
        if (updateInstalling) return
        if (!context.packageManager.canRequestPackageInstalls()) {
            pendingInstall = release
            updateMessage = try {
                context.startActivity(
                    Intent(AndroidSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                "Allow installs from this app on the next screen. The update continues when you come back."
            } catch (e: Exception) {
                pendingInstall = null
                if (openMyTvs != null) "This phone did not open the setting. In Android settings, allow Cable TV to install unknown apps, then tap Install again."
                else "This TV did not open the setting. In Android settings, allow Cable TV to install unknown apps, then press Install again."
            }
            return
        }
        pendingInstall = null
        updateInstalling = true
        updateMessage = "Downloading build ${release.versionCode}"
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { AppUpdater.download(release, File(context.cacheDir, "updates")) } }
            updateInstalling = false
            result
                .onSuccess { apk ->
                    updateMessage = null
                    runCatching { AppUpdater.install(context, apk) }
                        .onSuccess { onOpened() }
                        .onFailure { updateMessage = it.message ?: "The installer did not open." }
                }
                .onFailure { updateMessage = "The download did not finish. ${friendlyError(it)}" }
        }
    }

    var dueReminder by remember { mutableStateOf<Reminder?>(null) }
    var firedReminders by remember { mutableStateOf(setOf<String>()) }
    val reminderStore by rememberUpdatedState(userState)
    LaunchedEffect(profileId) {
        firedReminders = emptySet()
        while (true) {
            val lead = reminderLeadMs(playerOptionsStore.load().remindLeadMin)
            dueReminder = dueReminders(reminderStore.reminders(), System.currentTimeMillis(), firedReminders, lead).firstOrNull()
            delay(15_000)
        }
    }
    // Scheduled recordings. Android refuses to start the recording service while the app is in the
    // background, so a due recording waits until the app is on screen.
    LaunchedEffect(Unit) {
        val finished = mutableSetOf<String>()
        val warned = mutableSetOf<String>()
        while (true) {
            if (foreground && !RecordingService.isBusy()) {
                val schedule = withContext(Dispatchers.IO) {
                    runCatching { RecordingStore(context.filesDir).schedule() }.getOrDefault(emptyList())
                }
                val item = dueSchedule(schedule, System.currentTimeMillis(), finished).firstOrNull()
                if (item != null) {
                    if (RecordingService.start(context, item.id, item.url, item.title, item.channelName, item.end)) {
                        finished += item.id
                        showToast("Recording ${item.title}")
                    } else if (warned.add(item.id)) {
                        showToast("The recording could not start.")
                    }
                }
            }
            delay(20_000)
        }
    }

    // Each time the app comes on screen, at most once an hour, it looks for a new build. The first
    // check runs at launch, because the observer is told the app has already started.
    var updateCheckedAt by remember { mutableLongStateOf(0L) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) {
                val now = SystemClock.elapsedRealtime()
                if (updateCheckedAt == 0L || now - updateCheckedAt >= UPDATE_RECHECK_MS) {
                    updateCheckedAt = now
                    checkForUpdate(manual = false)
                }
            }
            // Back from the install-permission screen: carry on with the install the person asked for.
            if (event == Lifecycle.Event.ON_RESUME) {
                val waiting = pendingInstall
                if (waiting != null && context.packageManager.canRequestPackageInstalls()) {
                    installUpdate(waiting) { updatePrompt = null }
                }
            }
        }
        if (lifecycle == null) checkForUpdate(manual = false) else lifecycle.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }

    // ------------------------------------------------------------ Parental lock
    var settingsUnlocked by remember { mutableStateOf(false) }
    var pinFirst by remember { mutableStateOf("") }
    // Five wrong PINs in a row, for any purpose, pause the pad for 30 seconds.
    var pinFails by remember { mutableIntStateOf(0) }
    var pinBlocked by remember { mutableStateOf(false) }
    LaunchedEffect(pinBlocked) {
        if (!pinBlocked) return@LaunchedEffect
        delay(30_000)
        pinBlocked = false
        pinError = null
    }

    fun pinMatches(entered: String): Boolean {
        if (pinBlocked) {
            pinError = PIN_WAIT
            return false
        }
        if (store.checkPin(entered)) {
            pinFails = 0
            pinError = null
            return true
        }
        pinFails++
        if (pinFails >= 5) {
            pinFails = 0
            pinBlocked = true
            pinError = PIN_WAIT
        } else {
            pinError = PIN_WRONG
        }
        return false
    }

    fun pinSubtitle(normal: String): String = if (pinBlocked) PIN_WAIT else pinError ?: normal

    // ------------------------------------------------------------ Navigation
    fun go(target: Screen) {
        if (target == Screen.Settings && pinSet && !settingsUnlocked) {
            pinError = null
            pinPurpose = PinPurpose.UNLOCK
            return
        }
        // Leaving Settings locks it again.
        if (screen == Screen.Settings && target != Screen.Settings) settingsUnlocked = false
        // "Every time" asks again after the viewer leaves live TV.
        if (target != Screen.Live && playerOptions.pinGrace == PIN_GRACE_NONE) {
            pinUnlockedAt = 0L
            pinUnlockedChannel = null
        }
        // "Every time" for movies and shows ends the unlock once the viewer leaves the title screens.
        if (playerOptions.pinGrace == PIN_GRACE_NONE && target != Screen.OnDemand && target != Screen.Home && target != Screen.Search) {
            unlockedTitles = emptyMap()
        }
        if (target != Screen.Guide) previewBounds = null
        screen = target
    }
    open = ::go

    // ------------------------------------------------------------ Links
    // A cabletv:// link from Home Assistant or another app. It waits for the channel list, then tunes
    // the same way the guide does, so a locked channel still asks for the PIN. A link sent from a
    // paired phone is held here and handled the same way. The link from outside the app goes first.
    var companionLink by remember { mutableStateOf<String?>(null) }
    // A movie or show the phone asked to open. It goes through the same lock and detail page as On Demand.
    var companionTitle by remember { mutableStateOf<VodItem?>(null) }
    LaunchedEffect(companionTitle) {
        val item = companionTitle ?: return@LaunchedEffect
        companionTitle = null
        fun openItem() {
            vodOrigin = Screen.Home
            pendingVod = item
            go(Screen.OnDemand)
        }
        if (vodLocked(item)) askContentPin({ openItem() }, forTitle = vodKey(item)) else openItem()
    }
    val pendingLink = link ?: companionLink
    LaunchedEffect(pendingLink, loadedChannels, channelsLoading, channelError, settings.hasLiveSource) {
        val text = pendingLink ?: return@LaunchedEffect
        fun onHandled() {
            if (link != null) onLinkHandled() else companionLink = null
        }
        val request = parseChannelLink(text)
        // A Jellyfin title from the Lounge home screen opens its details page, through the same
        // lock as On Demand, so Resume is one press away.
        if (request is ChannelLink.JellyfinItem) {
            val item = if (settings.jellyfinServer.isBlank() || jellyfinToken.isBlank() || jellyfinUserId.isBlank()) null
            else withContext(Dispatchers.IO) {
                runCatching { JellyfinClient(settings.jellyfinServer, jellyfinToken, jellyfinUserId).item(request.id) }.getOrNull()
            }
            if (item != null) companionTitle = item else showToast("That title isn't available")
            onHandled()
            return@LaunchedEffect
        }
        if (request == null || !settings.hasLiveSource) {
            onHandled()
            return@LaunchedEffect
        }
        if (request == ChannelLink.Live) {
            go(Screen.Live)
            onHandled()
            return@LaunchedEffect
        }
        if (channelsLoading || (loadedChannels.isEmpty() && channelError == null)) return@LaunchedEffect
        val ch = findLinkedChannel(channels, request)
        when {
            // The list did not load. Live TV shows why, with Try again.
            loadedChannels.isEmpty() -> go(Screen.Live)
            ch == null -> showToast("${describeChannelLink(request)} is not in your channel list")
            else -> {
                tuneTo(ch)
                go(Screen.Live)
            }
        }
        onHandled()
    }

    // Saves a Jellyfin sign in or sign out for the active profile. Only the Jellyfin fields come from
    // [updated]. The rest is taken from what is saved now, so a live login saved a moment earlier
    // from the same form is kept.
    fun saveJellyfin(updated: Settings) {
        val merged = settings.copy(
            jellyfinServer = updated.jellyfinServer,
            jellyfinToken = updated.jellyfinToken,
            jellyfinUserId = updated.jellyfinUserId
        )
        if (merged.jellyfinToken.isBlank()) {
            store.clearProfileJellyfin(profileId)
            jfOverride = null
            if (profileId == ProfileStore.DEFAULT_ID) {
                store.save(merged)
                settings = merged
            }
        } else if (profileId == ProfileStore.DEFAULT_ID) {
            store.clearProfileJellyfin(profileId)
            jfOverride = null
            store.save(merged)
            settings = merged
        } else {
            if (settings.jellyfinServer != merged.jellyfinServer) {
                val serverOnly = settings.copy(jellyfinServer = merged.jellyfinServer)
                store.save(serverOnly)
                settings = serverOnly
            }
            store.saveProfileJellyfin(profileId, merged.jellyfinToken, merged.jellyfinUserId)
            jfOverride = merged.jellyfinToken to merged.jellyfinUserId
        }
    }

    // ------------------------------------------------------------ Phone companion
    // On a TV, paired phones can press keys, open channels, see what is playing and change settings
    // while the app is on screen. The server starts and stops with the app. It does not run on a phone.
    val isTv = remember { isTelevision(context) }
    val companionPrefs = remember { if (isTv) CompanionPrefs(context) else null }
    val companionHooks = remember { CompanionHooks() }
    val pairing = remember { PairingManager() }
    val companionServer = remember(companionPrefs) {
        val prefs = companionPrefs ?: return@remember null
        val mainHandler = Handler(Looper.getMainLooper())
        val backend = AppCompanionBackend(
            context = context,
            hooks = companionHooks,
            prefs = prefs,
            settingsStore = store,
            profileStore = profileStore,
            updater = SettingsUpdater(
                checkLive = { current, server, user, pass, m3u, stalkerUrl, stalkerMac, epgUrl ->
                    checkLiveLogin(current, server, user, pass, m3u, stalkerUrl, stalkerMac, epgUrl)
                },
                signIn = { current, server, user, pass -> signInJellyfin(current, server, user, pass) }
            ),
            main = MainThread(post = { mainHandler.post(it) }, isMain = { Looper.myLooper() == Looper.getMainLooper() }),
            activity = { context.findActivity() }
        )
        val pins = PinGate(hasPin = { store.hasPin() }, matches = { store.checkPin(it) })
        CompanionServer(context, MessageRouter(backend, pairing, pins), backend, pairing, companionHooks)
    }
    // What the phone reaches into. Set again on every composition, so each lambda sees the current state.
    SideEffect {
        companionHooks.screen.value = screen.companionName()
        companionHooks.settings = { settings }
        companionHooks.applySettings = { updated ->
            store.save(updated)
            settings = updated
        }
        companionHooks.saveJellyfin = { saveJellyfin(it) }
        companionHooks.signOutJellyfin = { saveJellyfin(settings.copy(jellyfinToken = "", jellyfinUserId = "")) }
        companionHooks.hiddenFilters = { hiddenTerms.joinToString(",") }
        companionHooks.setHiddenFilters = { value ->
            userState.setHiddenFilters(value)
            hiddenTerms = hiddenTermsOf(value)
        }
        companionHooks.jellyfinSignedIn = { jellyfinSignedIn }
        companionHooks.channels = { channels }
        companionHooks.favorites = { favorites }
        companionHooks.setFavorite = { id, on ->
            userState.setFavorite(id, on)
            favorites = userState.favorites()
        }
        companionHooks.refresh = {
            profiles = profileStore.profiles()
            pinSet = store.hasPin()
            favorites = userState.favorites()
            pinnedGroups = userState.pinnedCategories()
            hiddenTerms = hiddenTermsOf(userState.hiddenFilters() ?: settings.hiddenFilters)
        }
        companionHooks.openLink = { companionLink = it }
        companionHooks.vodCatalog = { shelves.movies to shelves.series }
        companionHooks.programsOf = { guide.schedule(it, withDesc = true) }
        companionHooks.openTitle = { companionTitle = it }
        companionHooks.showToast = showToast
    }
    DisposableEffect(lifecycle, companionServer) {
        val server = companionServer
        if (server == null) {
            onDispose { }
        } else {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> server.start()
                    Lifecycle.Event.ON_STOP -> server.stop()
                    else -> Unit
                }
            }
            // Adding the observer tells it the app has already started, which starts the server.
            if (lifecycle == null) server.start() else lifecycle.addObserver(observer)
            onDispose {
                lifecycle?.removeObserver(observer)
                server.release()
            }
        }
    }
    // The pairing code closes by itself when its two minutes are up.
    val pairingOffer by pairing.offer.collectAsState()
    LaunchedEffect(pairingOffer) {
        val offer = pairingOffer ?: return@LaunchedEffect
        while (true) {
            val left = offer.expiresAt - System.currentTimeMillis()
            if (left <= 0) {
                pairing.expireIfDue()
                break
            }
            delay(left)
        }
    }
    val pairedPhonesFlow = remember(companionPrefs) { companionPrefs?.pairedPhones ?: MutableStateFlow(emptyList<PairedPhone>()) }
    val pairedPhones by pairedPhonesFlow.collectAsState()

    var exitAt by remember { mutableLongStateOf(0L) }
    val nav = NavActions(
        select = { tab ->
            settingsDirect = false
            go(tab.toScreen())
        },
        back = {
            // Live TV returns here. Leaving the app can ask for a second Back, so one press does not close it.
            if (screen != Screen.Home) {
                go(Screen.Home)
            } else if (openMyTvs != null) {
                // On a phone, Home sits on top of My TVs.
                openMyTvs()
            } else if (!playerOptions.doubleBackToExit || SystemClock.elapsedRealtime() - exitAt < 2_000L) {
                (context as? Activity)?.finish()
            } else {
                exitAt = SystemClock.elapsedRealtime()
                showToast("Press Back again to exit")
            }
        },
        profileName = profileName,
        onProfile = { showProfiles = true }
    )

    // ------------------------------------------------------------ First launch
    var welcomeBusy by remember { mutableStateOf(false) }
    var welcomeMessage by remember { mutableStateOf<String?>(null) }
    fun welcomeReceived(fields: Map<String, String>) {
        welcomeBusy = true
        welcomeMessage = "Details received. Checking them now."
        scope.launch {
            var s = settings
            val problems = mutableListOf<String>()
            val wantsLive = listOf("xs", "xu", "xp", "m3u", "su", "sm", "epg").any { !fields[it].isNullOrBlank() }
            if (wantsLive) {
                runCatching {
                    checkLiveLogin(
                        s, fields["xs"].orEmpty(), fields["xu"].orEmpty(), fields["xp"].orEmpty(), fields["m3u"].orEmpty(),
                        fields["su"].orEmpty(), fields["sm"].orEmpty(), fields["epg"].orEmpty()
                    )
                }
                    .onSuccess { s = it }
                    .onFailure { problems += "Live TV: ${it.message}." }
            }
            if (!fields["js"].isNullOrBlank() && !fields["ju"].isNullOrBlank()) {
                runCatching { signInJellyfin(s, fields["js"].orEmpty(), fields["ju"].orEmpty(), fields["jp"].orEmpty()) }
                    .onSuccess { s = it }
                    .onFailure { problems += "Jellyfin: ${it.message ?: "sign in failed"}." }
            }
            fields["ha"]?.takeIf { it.isNotBlank() }?.let { s = s.copy(homeAssistantWebhook = normalizeWebhookUrl(it)) }
            welcomeBusy = false
            if (s != settings) {
                store.save(s)
                settings = s
            }
            if (problems.isEmpty() && (s.hasLiveSource || s.hasJellyfin)) {
                showToast("You are all set")
                go(if (s.hasLiveSource) Screen.Live else Screen.Home)
            } else {
                welcomeMessage = (problems.ifEmpty { listOf("Nothing was filled in on the phone.") } + "Scan the code again to fix it.").joinToString(" ")
            }
        }
    }

    // ------------------------------------------------------------ Overlays
    // A phone asking to pair shows its code over whatever is showing. It waits while the PIN pad or the
    // profile picker is up, and the update offer and reminders make way for it.
    val pairingShown = pairingOffer?.takeIf { pinPurpose == PinPurpose.NONE && !showProfiles }
    // A new build is offered over whatever is showing. It waits while the PIN pad or the profile picker is up.
    val updateShown = updatePrompt?.takeIf { pinPurpose == PinPurpose.NONE && !showProfiles && pairingShown == null }
    // A reminder shows over the live picture, Home and the guide. It waits while the PIN pad or the
    // update offer is up, and does not take the remote from a movie, search typing or Settings.
    val reminderShown = dueReminder?.takeIf {
        pinPurpose == PinPurpose.NONE && !showProfiles && updateShown == null && pairingShown == null &&
            screen in setOf(Screen.Live, Screen.Home, Screen.Guide)
    }
    // Live TV takes focus back when these close, so the next key press works.
    val overlayOpen = pinPurpose != PinPurpose.NONE || reminderShown != null || updateShown != null || pairingShown != null

    // The other screens get focus back too. When an overlay closes and nothing on the screen has
    // focus, the item that had it before is focused again, or the screen's first item.
    val screenFocus = remember { FocusRequester() }
    var screenHasFocus by remember { mutableStateOf(false) }
    var overlayWasOpen by remember { mutableStateOf(false) }
    val anyOverlay = overlayOpen || showProfiles
    LaunchedEffect(anyOverlay) {
        if (anyOverlay) {
            overlayWasOpen = true
            return@LaunchedEffect
        }
        if (!overlayWasOpen) return@LaunchedEffect
        overlayWasOpen = false
        if (screen == Screen.Live) return@LaunchedEffect
        // Give the screen a moment to place its own focus first.
        withFrameNanos { }
        withFrameNanos { }
        if (!screenHasFocus) runCatching { screenFocus.requestFocus() }
    }

    // ------------------------------------------------------------ Layout
    val density = LocalDensity.current
    Box(Modifier.fillMaxSize().background(Tv.Bg)) {
        val bounds = previewBounds
        val pip = screen == Screen.Guide
        if (liveActive && channels.isNotEmpty()) {
            // The guide shows the picture in its corner preview. Until that spot is measured, or on a
            // phone where there is none, the view stays attached at no size so it does not restart.
            val placement = when {
                !pip -> Modifier.fillMaxSize()
                bounds != null -> with(density) {
                    Modifier
                        .offset { IntOffset(bounds.left.roundToInt(), bounds.top.roundToInt()) }
                        .size(bounds.width.toDp(), bounds.height.toDp())
                        .clip(RoundedCornerShape(10.dp))
                }
                else -> Modifier.size(0.dp)
            }
            LiveVideo(live, placement.zIndex(if (pip) 2f else 0f))
        }

        Box(
            Modifier
                .fillMaxSize()
                .zIndex(1f)
                .onFocusChanged { screenHasFocus = it.hasFocus }
                .focusRequester(screenFocus)
                .focusRestorer()
                .focusGroup()
        ) {
            CompositionLocalProvider(LocalArtBlur provides artBlur) {
                when (screen) {
                    Screen.Welcome -> WelcomeScreen(
                        busy = welcomeBusy,
                        message = welcomeMessage,
                        onReceived = { welcomeReceived(it) },
                        onUseRemote = {
                            settingsPane = SettingsPane.Live
                            settingsDirect = true
                            go(Screen.Settings)
                        }
                    )
                    Screen.Live -> LiveTvScreen(
                        cast = cast,
                        channels = channels,
                        index = index,
                        player = live,
                        guide = guide,
                        favorites = favorites,
                        recents = recents,
                        group = channelGroup,
                        onGroupChange = { channelGroup = it },
                        loading = channelsLoading,
                        error = channelError,
                        canReplay = true,
                        onMultiView = { go(Screen.Multi) },
                        onRecord = { ch, program -> record(ch, program) },
                        replaying = replay != null,
                        onTune = { i -> channels.getOrNull(i)?.let { tuneTo(it) } },
                        onPreview = { id -> previewId = id },
                        onStep = { stepChannel(it) },
                        onToggleFavorite = toggleFavorite,
                        pinnedGroups = pinnedGroups,
                        onTogglePin = togglePin,
                        onReplay = { ch, p -> startReplay(ch, p) },
                        onReturnToLive = { returnToLive("Back to live") },
                        onOpenGuide = { go(Screen.Guide) },
                        onOpenHome = { go(Screen.Home) },
                        onOpenSearch = { go(Screen.Search) },
                        onLastChannel = { tuneToPrevious() },
                        onExit = { go(Screen.Home) },
                        showToast = showToast,
                        locked = channelLocked,
                        onUnlock = { askContentPin(null, current?.id) },
                        overlayOpen = overlayOpen,
                        onReload = { channelReload++ },
                        onOpenSettings = {
                            settingsPane = SettingsPane.Live
                            settingsDirect = true
                            go(Screen.Settings)
                        }
                    )
                    Screen.Home -> HomeScreen(
                        nav = nav,
                        channels = channels,
                        current = current,
                        guide = guide,
                        favorites = favorites,
                        recents = recents,
                        shelves = shelves,
                        hasLive = settings.hasLiveSource,
                        loadingChannels = channelsLoading,
                        channelError = channelError,
                        onRetry = { channelReload++ },
                        onWatch = { go(Screen.Live) },
                        onGuide = { go(Screen.Guide) },
                        onTune = { ch ->
                            tuneTo(ch)
                            go(Screen.Live)
                        },
                        onOpenVod = { item ->
                            fun openItem() {
                                vodOrigin = Screen.Home
                                pendingVod = item
                                go(Screen.OnDemand)
                            }
                            if (vodLocked(item)) askContentPin({ openItem() }, forTitle = vodKey(item)) else openItem()
                        },
                        onSetUp = {
                            settingsPane = SettingsPane.Live
                            settingsDirect = true
                            go(Screen.Settings)
                        }
                    )
                    Screen.Guide -> GuideScreen(
                        nav = nav,
                        channels = channels,
                        currentId = current?.id,
                        favorites = favorites,
                        recents = recents,
                        guide = guide,
                        loading = channelsLoading,
                        group = channelGroup,
                        onGroupChange = { channelGroup = it },
                        onWatch = { ch ->
                            tuneTo(ch)
                            go(Screen.Live)
                        },
                        onReplay = { ch, program -> startReplay(ch, program) },
                        onRemind = { ch, program -> remind(ch, program) },
                        onRecord = { ch, program -> record(ch, program) },
                        onToggleFavorite = toggleFavorite,
                        pinnedGroups = pinnedGroups,
                        onTogglePin = togglePin,
                        onPreviewBounds = { previewBounds = it },
                        showToast = showToast,
                        guideRefreshing = guideRefreshing,
                        onRefreshGuide = { refreshGuide() }
                    )
                    Screen.Multi -> MultiViewScreen(
                        channels = channels,
                        start = index,
                        onExit = { ch ->
                            tuneTo(ch)
                            go(Screen.Live)
                        },
                        isLocked = { lockedNow(it) },
                        resolve = { ch ->
                            val portal = stalker
                            when {
                                ch.origin != "stalker" -> ch.streamUrl
                                portal == null -> null
                                else -> withContext(Dispatchers.IO) { runCatching { portal.resolveLink(ch.streamUrl) }.getOrNull() }
                            }
                        },
                        onClose = { go(Screen.Live) },
                        guide = guide,
                        favorites = favorites,
                        recents = recents
                    )
                    Screen.OnDemand -> OnDemandScreen(
                        cast = cast,
                        nav = nav,
                        settings = settings,
                        jellyfinToken = jellyfinToken,
                        jellyfinUserId = jellyfinUserId,
                        shelves = shelves,
                        userState = userState,
                        pendingVod = pendingVod,
                        onPendingConsumed = { pendingVod = null },
                        onPlaybackEnded = { shelvesTick++ },
                        onWatchedChanged = { shelvesTick++ },
                        onLeaveDetail = {
                            val back = vodOrigin
                            vodOrigin = Screen.OnDemand
                            if (back != Screen.OnDemand) go(back)
                        },
                        requireUnlock = { item, proceed -> if (vodLocked(item)) askContentPin(proceed, forTitle = vodKey(item)) else proceed() }
                    )
                    Screen.Search -> SearchScreen(
                        nav = nav,
                        query = searchQuery,
                        onType = { key -> searchQuery = typedQuery(searchQuery, key) },
                        onQuery = { searchQuery = it },
                        channels = channels,
                        favorites = favorites,
                        profileId = profileId,
                        guide = guide,
                        settings = settings,
                        onToggleFavorite = { ch ->
                            val adding = ch.id !in favorites
                            toggleFavorite(ch)
                            showToast(if (adding) "Added ${ch.name} to favorites" else "Removed ${ch.name} from favorites")
                        },
                        onPlayChannel = { ch ->
                            tuneTo(ch)
                            go(Screen.Live)
                        },
                        onOpenProgramme = { ch, program -> startReplay(ch, program) },
                        onOpenVod = { item ->
                            fun openItem() {
                                vodOrigin = Screen.Search
                                pendingVod = item
                                go(Screen.OnDemand)
                            }
                            if (vodLocked(item)) askContentPin({ openItem() }, forTitle = vodKey(item)) else openItem()
                        }
                    )
                    Screen.Settings -> SettingsScreen(
                        nav = nav,
                        settings = settings,
                        onSave = { updated ->
                            store.save(updated)
                            settings = updated
                        },
                        startPane = settingsPane,
                        openPane = settingsDirect,
                        channelCount = channels.size,
                        allChannels = loadedChannels,
                        profiles = profiles,
                        activeProfileId = profileId,
                        onSwitchProfile = { switchProfile(it) },
                        onAddProfile = { name ->
                            profileStore.add(name)
                            profiles = profileStore.profiles()
                        },
                        onRemoveProfile = { id ->
                            val wasActive = id == profileId
                            profileStore.remove(id)
                            store.clearProfileJellyfin(id)
                            profiles = profileStore.profiles()
                            profileId = profileStore.active()
                            if (wasActive) {
                                unlockedTitles = emptyMap()
                                pinUnlockedAt = 0L
                                pinUnlockedChannel = null
                            }
                        },
                        pinSet = pinSet,
                        onSetPin = {
                            pinError = null
                            pinPurpose = PinPurpose.SET_NEW
                        },
                        onRemovePin = {
                            pinError = null
                            pinPurpose = PinPurpose.REMOVE
                        },
                        update = update,
                        updateMessage = updateMessage,
                        updateChecking = updateChecking,
                        updateInstalling = updateInstalling,
                        onCheckUpdate = { checkForUpdate(manual = true) },
                        onInstallUpdate = { installUpdate(it) },
                        lastCrash = lastCrash,
                        onClearCrash = {
                            CrashLog.clear(context)
                            lastCrash = null
                        },
                        showToast = showToast,
                        hiddenFilters = hiddenTerms.joinToString(","),
                        onHiddenFilters = { value ->
                            userState.setHiddenFilters(value)
                            hiddenTerms = hiddenTermsOf(value)
                        },
                        guideRefreshing = guideRefreshing,
                        onRefreshGuide = { refreshGuide() },
                        onJellyfinSave = { saveJellyfin(it) },
                        onBackupExportJson = { backupStore.backupJson() },
                        onBackupRestoreJson = { json -> backupStore.restoreBackup(json) },
                        onBackupExport = { uri -> backupStore.writeBackup(uri) },
                        onBackupRestore = { uri -> backupStore.restoreBackup(uri) },
                        vodCategories = vodCategories,
                        jellyfinSignedIn = jellyfinSignedIn,
                        pairedPhones = if (isTv) pairedPhones else null,
                        onRemovePhone = { fingerprint ->
                            companionPrefs?.removePaired(fingerprint)
                            companionServer?.closeConnections(fingerprint)
                        }
                    )
                }
            }
        }

        if (showProfiles) {
            ProfilePicker(
                profiles = profiles,
                activeId = profileId,
                onPick = { id ->
                    switchProfile(id)
                    showProfiles = false
                    showToast("Switched to ${profiles.firstOrNull { it.id == id }?.name ?: "profile"}")
                },
                onManage = {
                    showProfiles = false
                    settingsPane = SettingsPane.Profiles
                    settingsDirect = true
                    go(Screen.Settings)
                },
                onClose = { showProfiles = false },
                modifier = Modifier.zIndex(3f)
            )
        }

        // The PIN pad sits over whatever is showing.
        Box(Modifier.zIndex(4f)) {
            when (pinPurpose) {
                PinPurpose.NONE -> Unit
                PinPurpose.UNLOCK -> PinPad(
                    title = "Enter your PIN",
                    subtitle = pinSubtitle("Settings are locked."),
                    onComplete = { entered ->
                        if (pinMatches(entered)) {
                            settingsUnlocked = true
                            pinPurpose = PinPurpose.NONE
                            go(Screen.Settings)
                        }
                    },
                    onCancel = { pinPurpose = PinPurpose.NONE }
                )
                PinPurpose.SET_NEW -> PinPad(
                    title = "Choose a PIN",
                    subtitle = pinError ?: "Four numbers you will remember.",
                    onComplete = { entered ->
                        pinFirst = entered
                        pinError = null
                        pinPurpose = PinPurpose.SET_CONFIRM
                    },
                    onCancel = { pinPurpose = PinPurpose.NONE }
                )
                PinPurpose.SET_CONFIRM -> PinPad(
                    title = "Enter it again",
                    subtitle = "To make sure.",
                    onComplete = { entered ->
                        if (entered == pinFirst) {
                            store.setPin(entered)
                            pinSet = true
                            pinPurpose = PinPurpose.NONE
                            showToast("PIN set. Settings now need it.")
                        } else {
                            pinError = "Those did not match. Start again."
                            pinPurpose = PinPurpose.SET_NEW
                        }
                    },
                    onCancel = { pinPurpose = PinPurpose.NONE }
                )
                PinPurpose.CONTENT -> PinPad(
                    title = "Enter your PIN",
                    subtitle = pinSubtitle("This is locked."),
                    onComplete = { entered ->
                        if (pinMatches(entered)) {
                            val title = pinForTitle
                            if (title != null) {
                                // A movie or show unlocks only itself, or the show as a whole. Under "Until a
                                // different locked channel or title" a new title replaces the one before.
                                // Timed grace still covers live TV as before, but "Every time" leaves live TV alone.
                                val now = System.currentTimeMillis()
                                unlockedTitles = if (playerOptions.pinGrace == PIN_GRACE_UNTIL_CLEAR) {
                                    mapOf(title to now)
                                } else {
                                    unlockedTitles + (title to now)
                                }
                                if (playerOptions.pinGrace != PIN_GRACE_NONE) {
                                    pinUnlockedAt = now
                                    pinUnlockedChannel = current?.id
                                }
                            } else {
                                pinUnlockedAt = System.currentTimeMillis()
                                pinUnlockedChannel = pinForChannel ?: current?.id
                            }
                            pinForChannel = null
                            pinForTitle = null
                            pinPurpose = PinPurpose.NONE
                            val next = afterUnlock
                            afterUnlock = null
                            next?.invoke()
                        }
                    },
                    onCancel = {
                        pinPurpose = PinPurpose.NONE
                        afterUnlock = null
                    }
                )
                PinPurpose.REMOVE -> PinPad(
                    title = "Turn off the lock",
                    subtitle = pinSubtitle("Enter the current PIN."),
                    onComplete = { entered ->
                        if (pinMatches(entered)) {
                            store.setPin("")
                            pinSet = false
                            pinPurpose = PinPurpose.NONE
                            showToast("Parental lock is off")
                        }
                    },
                    onCancel = { pinPurpose = PinPurpose.NONE }
                )
            }
        }

        updateShown?.let { release ->
            UpdatePrompt(
                release = release,
                message = updateMessage,
                busy = updateInstalling,
                onInstall = { installUpdate(release) { updatePrompt = null } },
                onLater = {
                    UpdateSnooze.shared.later(updateCheckedAt)
                    updatePrompt = null
                    updateMessage = null
                },
                modifier = Modifier.zIndex(5f)
            )
        }

        pairingShown?.let { offer ->
            PairingPrompt(offer = offer, onCancel = { pairing.cancel() }, modifier = Modifier.zIndex(6f))
        }

        reminderShown?.let { reminder ->
            ReminderPopup(
                reminder = reminder,
                onWatch = {
                    firedReminders = firedReminders + reminderKey(reminder)
                    dueReminder = null
                    val ch = channels.firstOrNull { it.id == reminder.channelId }
                    if (ch == null) {
                        showToast("${reminder.channelName} is not in your channel list")
                    } else {
                        tuneTo(ch)
                        go(Screen.Live)
                    }
                },
                onDismiss = {
                    firedReminders = firedReminders + reminderKey(reminder)
                    dueReminder = null
                },
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 24.dp).then(if (LocalTouch.current) Modifier.padding(horizontal = 16.dp).widthIn(max = 460.dp) else Modifier).zIndex(5f)
            )
        }

        AnimatedVisibility(
            visible = toast != null,
            enter = fadeIn(),
            exit = fadeOut(),
            // Above the tabs along the bottom of a phone.
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = if (LocalTouch.current) 76.dp else 28.dp).then(if (LocalTouch.current) Modifier.padding(horizontal = 16.dp) else Modifier).zIndex(5f)
        ) {
            Text(
                toast.orEmpty(),
                style = TvType.SmallStrong,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .widthIn(max = 560.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Tv.Surface3)
                    .padding(horizontal = 18.dp, vertical = 10.dp)
            )
        }
    }
}

/**
 * On a phone, the keyboard shrinks the app instead of covering it, so what is being typed and the
 * results stay in view. The setting goes back to what it was when this leaves the screen.
 */
@Composable
private fun KeyboardMakesRoom() {
    if (!LocalTouch.current) return
    val window = LocalContext.current.activity()?.window ?: return
    DisposableEffect(window) {
        val before = window.attributes.softInputMode
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        onDispose { window.setSoftInputMode(before) }
    }
}

/**
 * A programme the viewer asked to be reminded about is starting. Watch takes focus, Back dismisses,
 * and it goes by itself after the number of seconds chosen in player options. Thirty is the usual length.
 * Reminders are only checked while the app is open, so this does not schedule an alarm.
 * When the viewer asked the reminder to wake the device, a partial wake lock is held only while
 * this popup is on screen, then released.
 */
@Composable
private fun ReminderPopup(reminder: Reminder, onWatch: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val dismiss by rememberUpdatedState(onDismiss)
    val watch = remember { FocusRequester() }
    val options = remember(reminder) {
        runCatching { PlayerOptionsStore(context).load() }.getOrNull()
    }
    val popupMs = ((options?.reminderPopupSec ?: 30).coerceIn(5, 120)) * 1_000L
    val wakeDevice = options?.reminderWakesDevice == true
    BackHandler { dismiss() }
    LaunchedEffect(reminder) {
        withFrameNanos { }
        runCatching { watch.requestFocus() }
    }
    LaunchedEffect(reminder) {
        delay(popupMs)
        dismiss()
    }
    DisposableEffect(reminder) {
        val lock = if (!wakeDevice) {
            null
        } else {
            runCatching {
                val power = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                if (power == null) {
                    null
                } else {
                    power.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "cabletv:reminder").apply {
                        setReferenceCounted(false)
                        // A timeout so a missed dispose cannot hold the processor open.
                        acquire(popupMs + 5_000L)
                    }
                }
            }.getOrNull()
        }
        onDispose {
            runCatching { if (lock?.isHeld == true) lock.release() }
        }
    }
    Column(
        modifier
            .trapFocus()
            .clip(RoundedCornerShape(16.dp))
            .background(Tv.Surface3)
            .padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("${reminder.title} is starting on ${reminder.channelName}", style = TvType.BodyStrong, textAlign = if (LocalTouch.current) TextAlign.Center else null)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton("Watch", onWatch, modifier = Modifier.focusRequester(watch))
            PillButton("Dismiss", { dismiss() })
        }
    }
}

/**
 * A new build was found when the app opened. Install now downloads it and opens Android's
 * installer, which asks to confirm. Later and Back put it away until the app is opened again
 * an hour or more from now. Settings, Updates still has it.
 */
@Composable
private fun UpdatePrompt(
    release: AppUpdater.Release,
    message: String?,
    busy: Boolean,
    onInstall: () -> Unit,
    onLater: () -> Unit,
    modifier: Modifier = Modifier
) {
    val later by rememberUpdatedState(onLater)
    val install = remember { FocusRequester() }
    BackHandler { later() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { install.requestFocus() }
    }
    // Taps are handled without making the backdrop or the card focusable, so the remote only
    // ever lands on the two buttons. A tap outside the card means Later.
    Box(
        modifier
            .fillMaxSize()
            .background(Color(0x99000000))
            .pointerInput(Unit) { detectTapGestures { later() } },
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier
                .trapFocus()
                .padding(16.dp)
                .widthIn(max = 460.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Tv.Surface3)
                .pointerInput(Unit) { detectTapGestures { } }
                .then(if (LocalTouch.current) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(22.dp)
        ) {
            Text("A new version is ready", style = TvType.Title)
            Spacer(Modifier.height(6.dp))
            Text(
                "Build ${release.versionCode} is available. You have build ${BuildConfig.VERSION_CODE}. Android asks you to confirm before it installs.",
                style = TvType.Small,
                color = Tv.Ink2
            )
            if (message != null) {
                Spacer(Modifier.height(10.dp))
                Text(message, style = TvType.SmallStrong, color = Tv.Ink2)
            }
            Spacer(Modifier.height(16.dp))
            ButtonRow {
                PillButton(
                    if (busy) "Downloading" else "Install now",
                    onInstall,
                    modifier = Modifier.focusRequester(install),
                    icon = TvIcons.Download,
                    enabled = !busy
                )
                PillButton("Later", { later() })
            }
        }
    }
}

/** Opens from the name at the top right. Picking a profile switches favorites, recents and resume points. */
@Composable
private fun ProfilePicker(
    profiles: List<Profile>,
    activeId: String,
    onPick: (String) -> Unit,
    onManage: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler { onClose() }
    val touch = LocalTouch.current
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { first.requestFocus() }
    }
    Box(
        modifier
            .fillMaxSize()
            .background(Color(0x80000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onClose() }
    ) {
        Column(
            Modifier
                .align(Alignment.TopEnd)
                .trapFocus()
                .padding(top = if (touch) 16.dp else 52.dp, end = if (touch) 16.dp else 32.dp, bottom = if (touch) 16.dp else 0.dp)
                .width(if (touch) 290.dp else 250.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Tv.Surface2)
                .then(if (touch) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text("Who is watching?", style = TvType.CaptionStrong, color = Tv.Ink3, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
            profiles.forEach { p ->
                Focusable(
                    onClick = { onPick(p.id) },
                    modifier = (if (p.id == activeId) Modifier.focusRequester(first) else Modifier).fillMaxWidth().height(tapHeight(44.dp)),
                    shape = RoundedCornerShape(10.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(p.name, Modifier.size(26.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(p.name, style = TvType.BodyStrong, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (p.id == activeId) Icon(TvIcons.Check, contentDescription = "Active", tint = if (LocalFocused.current) Tv.FocusInk else Tv.Accent, modifier = Modifier.size(16.dp))
                    }
                }
            }
            Focusable(onClick = onManage, modifier = Modifier.fillMaxWidth().height(tapHeight(40.dp)), shape = RoundedCornerShape(10.dp), contentAlignment = Alignment.CenterStart) {
                Text("Manage profiles", style = TvType.SmallStrong, color = ink2, modifier = Modifier.padding(start = 48.dp))
            }
        }
    }
}
