package com.dallas.cabletv.ui

import android.app.Activity
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dallas.cabletv.BuildConfig
import com.dallas.cabletv.data.AppUpdater
import com.dallas.cabletv.data.HomeAssistantReporter
import com.dallas.cabletv.data.displayHost
import com.dallas.cabletv.data.maskedLogin
import com.dallas.cabletv.data.friendlyError
import com.dallas.cabletv.data.isWebhookUrl
import com.dallas.cabletv.data.normalizeWebhookUrl
import com.dallas.cabletv.data.tvDeviceName
import com.dallas.cabletv.data.JellyfinClient
import com.dallas.cabletv.data.SegmentKind
import com.dallas.cabletv.data.VodPrefs
import com.dallas.cabletv.data.epgAddresses
import com.dallas.cabletv.data.LiveChannel
import com.dallas.cabletv.data.PHONE_BACKUP_JSON_FIELD
import com.dallas.cabletv.data.Profile
import com.dallas.cabletv.data.ProfileStore
import com.dallas.cabletv.data.Settings
import com.dallas.cabletv.data.RecordingStore
import com.dallas.cabletv.data.RecordingService
import com.dallas.cabletv.data.StalkerClient
import com.dallas.cabletv.data.XtreamClient
import com.dallas.cabletv.data.companion.server.PairedPhone
import com.dallas.cabletv.data.ChannelFilter
import com.dallas.cabletv.data.Recording
import com.dallas.cabletv.data.ScheduledRecording
import com.dallas.cabletv.data.notStartedYet
import com.dallas.cabletv.data.channelFilters
import com.dallas.cabletv.data.channelMatches
import com.dallas.cabletv.data.normalizeStalkerMac
import com.dallas.cabletv.data.xtreamLoginFields
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

enum class SettingsPane(val label: String, val icon: ImageVector) {
    Phone("Set up with your phone", TvIcons.Phone),
    Live("Live TV", TvIcons.Tv),
    Picture("Picture & sound", TvIcons.Tv),
    Library("Movies & Shows", TvIcons.Film),
    Channels("Channel list", TvIcons.Eye),
    Profiles("Profiles", TvIcons.People),
    Lock("Parental lock", TvIcons.Lock),
    Recordings("Recordings", TvIcons.Download),
    HomeAssistant("Home Assistant", TvIcons.Home),
    Backup("Backup & restore", TvIcons.Download),
    Updates("Updates", TvIcons.Download)
}

/** Adds http:// to an address typed without a scheme, such as 192.168.1.5:8096. */
private fun withHttpScheme(address: String): String {
    val t = address.trim()
    if (t.isEmpty() || Regex("^[A-Za-z][A-Za-z0-9+.-]*://").containsMatchIn(t)) return t
    return "http://$t"
}

private fun phoneBool(value: String?): Boolean =
    value == "1" || value.equals("true", ignoreCase = true) || value.equals("on", ignoreCase = true)

/**
 * Checks a TV provider login, a playlist, or a Stalker portal, and keeps whichever were filled in.
 * A provider login or portal that is already saved unchanged was checked when it was saved, so it
 * is not checked again. That way a new guide link saves even while the provider is down.
 */
suspend fun checkLiveLogin(
    current: Settings,
    server: String,
    user: String,
    pass: String,
    m3u: String,
    stalkerUrl: String = "",
    stalkerMac: String = "",
    epgUrl: String = ""
): Settings =
    withContext(Dispatchers.IO) {
        val playlist = withHttpScheme(m3u)
        val portal = withHttpScheme(stalkerUrl)
        var mac = stalkerMac.trim()
        val guides = epgAddresses(epgUrl)
        if (epgUrl.isNotBlank()) {
            require(guides.isNotEmpty()) { "The guide link needs to start with http:// or https://" }
        }
        // A pasted playlist link in the server field fills in a blank username and password.
        val (xs, xu, xp) = if (server.isNotBlank() || user.isNotBlank() || pass.isNotBlank()) {
            xtreamLoginFields(server, user, pass)
        } else {
            Triple("", "", "")
        }
        val hasPortal = xs.isNotEmpty() || xu.isNotEmpty() || xp.isNotEmpty()
        val hasStalker = portal.isNotEmpty() || mac.isNotEmpty()
        var expiry = current.subscriptionExpiryMs
        if (hasPortal) {
            require(xs.isNotEmpty() && xu.isNotEmpty() && xp.isNotEmpty()) { "Fill in the server, username and password" }
            val unchanged = current.hasXtream && xs == current.xtreamServer && xu == current.xtreamUser && xp == current.xtreamPass
            if (!unchanged) {
                val client = XtreamClient(xs, xu, xp)
                client.requireActive()
                expiry = client.subscriptionExpiryMs()
            }
        }
        if (hasStalker) {
            require(portal.isNotEmpty() && mac.isNotEmpty()) { "Enter the portal address and the MAC address" }
            val normalized = runCatching { normalizeStalkerMac(mac) }.getOrNull()
            require(normalized != null) { "The MAC address should look like 00:1A:79:12:34:56" }
            mac = normalized
            val savedMac = runCatching { normalizeStalkerMac(current.stalkerMac) }.getOrDefault(current.stalkerMac)
            val unchanged = current.hasStalker && portal == current.stalkerUrl && mac == savedMac
            if (!unchanged) StalkerClient(portal, mac).connect()
        }
        if (!hasPortal && playlist.isEmpty() && !hasStalker) {
            require(guides.isEmpty()) { "The guide link is ready, but the channels still need a provider login or a playlist" }
            require(false) { "Enter a provider login, a playlist link, or a portal" }
        }
        current.copy(
            xtreamServer = xs,
            xtreamUser = xu,
            xtreamPass = xp,
            m3uUrl = playlist,
            epgUrl = guides.joinToString(","),
            stalkerUrl = portal,
            stalkerMac = mac,
            subscriptionExpiryMs = expiry
        )
    }

/** Signs in to Jellyfin and returns the settings to save. The password is used once and not stored. */
suspend fun signInJellyfin(current: Settings, server: String, user: String, pass: String): Settings =
    withContext(Dispatchers.IO) {
        val js = withHttpScheme(server).trimEnd('/')
        require(js.isNotEmpty() && user.isNotBlank()) { "Enter the server address and username" }
        val (token, userId) = JellyfinClient.login(js, user.trim(), pass)
        current.copy(jellyfinServer = js, jellyfinToken = token, jellyfinUserId = userId)
    }

/** What the person has typed but not saved yet. Phone setup fills these in too. */
private class Drafts(s: Settings) {
    var xs by mutableStateOf(s.xtreamServer)
    var xu by mutableStateOf(s.xtreamUser)
    var xp by mutableStateOf(s.xtreamPass)
    var m3u by mutableStateOf(s.m3uUrl)
    var epg by mutableStateOf(s.epgUrl)
    var su by mutableStateOf(s.stalkerUrl)
    var sm by mutableStateOf(s.stalkerMac)
    var js by mutableStateOf(s.jellyfinServer)
    var ju by mutableStateOf("")
    var jp by mutableStateOf("")
    var ha by mutableStateOf(s.homeAssistantWebhook)

    /**
     * Brings fields that have no typed changes up to date when the saved settings changed from
     * somewhere else, such as a paired phone. A field the person is typing in is left alone.
     */
    fun follow(old: Settings, new: Settings) {
        if (xs == old.xtreamServer) xs = new.xtreamServer
        if (xu == old.xtreamUser) xu = new.xtreamUser
        if (xp == old.xtreamPass) xp = new.xtreamPass
        if (m3u == old.m3uUrl) m3u = new.m3uUrl
        if (epg == old.epgUrl) epg = new.epgUrl
        if (su == old.stalkerUrl) su = new.stalkerUrl
        if (sm == old.stalkerMac) sm = new.stalkerMac
        if (js == old.jellyfinServer) js = new.jellyfinServer
        if (ha == old.homeAssistantWebhook) ha = new.homeAssistantWebhook
    }

    /** True when a Live TV, Jellyfin or Home Assistant field holds something that was not saved. */
    fun unsaved(s: Settings): Boolean =
        xs.trim() != s.xtreamServer || xu.trim() != s.xtreamUser || xp.trim() != s.xtreamPass ||
            m3u.trim() != s.m3uUrl || epg.trim() != s.epgUrl || su.trim() != s.stalkerUrl || sm.trim() != s.stalkerMac ||
            js.trim() != s.jellyfinServer || ju.isNotBlank() || jp.isNotEmpty() ||
            normalizeWebhookUrl(ha) != s.homeAssistantWebhook
}

/**
 * Settings in sections. On a TV the sections are listed on the left and moving through them shows
 * each one on the right. Each section saves by itself, so there is no Save button to forget.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SettingsScreen(
    nav: NavActions,
    settings: Settings,
    onSave: (Settings) -> Unit,
    startPane: SettingsPane,
    /** On a phone, opens [startPane] itself instead of the list of sections. */
    openPane: Boolean = false,
    channelCount: Int,
    allChannels: List<LiveChannel>,
    profiles: List<Profile>,
    activeProfileId: String,
    onSwitchProfile: (String) -> Unit,
    onAddProfile: (String) -> Unit,
    onRemoveProfile: (String) -> Unit,
    pinSet: Boolean,
    onSetPin: () -> Unit,
    onRemovePin: () -> Unit,
    update: AppUpdater.Release?,
    updateMessage: String?,
    updateChecking: Boolean,
    updateInstalling: Boolean,
    onCheckUpdate: () -> Unit,
    onInstallUpdate: (AppUpdater.Release) -> Unit,
    lastCrash: String?,
    onClearCrash: () -> Unit,
    showToast: (String) -> Unit,
    hiddenFilters: String,
    onHiddenFilters: (String) -> Unit,
    onJellyfinSave: (Settings) -> Unit,
    onBackupExportJson: () -> String,
    onBackupRestoreJson: (String) -> Unit,
    onBackupExport: suspend (Uri) -> Unit,
    onBackupRestore: suspend (Uri) -> Unit,
    guideRefreshing: Boolean,
    onRefreshGuide: () -> Unit,
    vodCategories: List<String> = emptyList(),
    jellyfinSignedIn: Boolean = settings.hasJellyfin,
    /** The phones paired with this TV, or null on a device that does not pair phones. */
    pairedPhones: List<PairedPhone>? = null,
    onRemovePhone: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val touch = LocalTouch.current
    // Setting up with a phone is for a TV. On the phone itself the fields are right here.
    val panes = remember(touch) { SettingsPane.entries.filter { !touch || it != SettingsPane.Phone } }
    var pane by rememberSaveable { mutableStateOf(if (startPane in panes) startPane else panes.first()) }
    var narrowOpen by rememberSaveable { mutableStateOf(touch && openPane) }
    val drafts = remember { Drafts(settings) }
    val scope = rememberCoroutineScope()
    var liveBusy by remember { mutableStateOf(false) }
    var liveMessage by remember { mutableStateOf<String?>(null) }
    var libraryBusy by remember { mutableStateOf(false) }
    var libraryMessage by remember { mutableStateOf<String?>(null) }
    var phoneMessage by remember { mutableStateOf<String?>(null) }
    var backupBusy by remember { mutableStateOf(false) }
    var backupMessage by remember { mutableStateOf<String?>(null) }
    var suppressUnsavedNotice by remember { mutableStateOf(false) }
    val latest by rememberUpdatedState(settings)
    val latestToast by rememberUpdatedState(showToast)

    // A change made from a paired phone shows in the fields here, so leaving does not say it was lost.
    var seenSettings by remember { mutableStateOf(settings) }
    LaunchedEffect(settings) {
        if (settings != seenSettings) {
            drafts.follow(seenSettings, settings)
            seenSettings = settings
        }
    }

    // Leaving Settings with typed changes that were never saved says so, instead of losing them quietly.
    DisposableEffect(Unit) {
        onDispose {
            if (!suppressUnsavedNotice && drafts.unsaved(latest)) latestToast("Changes in Settings were not saved.")
        }
    }

    // Checks and saves the live TV fields on top of [base]. Returns the saved settings, or null.
    suspend fun checkLive(base: Settings, after: (String) -> Unit): Settings? {
        liveBusy = true
        liveMessage = "Checking your login"
        val result = runCatching { checkLiveLogin(base, drafts.xs, drafts.xu, drafts.xp, drafts.m3u, drafts.su, drafts.sm, drafts.epg) }
        result
            .onSuccess {
                drafts.xs = it.xtreamServer
                drafts.xu = it.xtreamUser
                drafts.xp = it.xtreamPass
                drafts.m3u = it.m3uUrl
                drafts.epg = it.epgUrl
                drafts.su = it.stalkerUrl
                drafts.sm = it.stalkerMac
                onSave(it)
                liveMessage = "Saved. Your channels are loading."
                after("Live TV is connected.")
            }
            .onFailure {
                liveMessage = "${(it.message ?: "That did not work").trimEnd('.')}."
                after("Live TV did not connect: ${(it.message ?: "unknown error").trimEnd('.')}.")
            }
        liveBusy = false
        return result.getOrNull()
    }

    // Signs in to Jellyfin on top of [base]. Returns the saved settings, or null.
    suspend fun signIn(base: Settings, after: (String) -> Unit): Settings? {
        libraryBusy = true
        libraryMessage = "Signing in"
        val result = runCatching { signInJellyfin(base, drafts.js, drafts.ju, drafts.jp) }
        result
            .onSuccess {
                onJellyfinSave(it)
                drafts.js = it.jellyfinServer
                drafts.ju = ""
                drafts.jp = ""
                libraryMessage = "Signed in."
                after("Jellyfin is signed in.")
            }
            .onFailure {
                libraryMessage = "Sign in failed. ${it.message ?: ""}".trim()
                after("Jellyfin did not sign in.")
            }
        libraryBusy = false
        return result.getOrNull()
    }

    fun saveLive() {
        scope.launch { checkLive(latest) {} }
    }

    fun saveLibrary() {
        scope.launch { signIn(latest) {} }
    }

    // Details from the phone are filled in and saved right away, then the result is shown here.
    fun fromPhone(fields: Map<String, String>) {
        fields[PHONE_BACKUP_JSON_FIELD]?.let { json ->
            phoneMessage = "Backup received. Restoring it now."
            scope.launch {
                val result = withContext(Dispatchers.IO) { runCatching { onBackupRestoreJson(json) } }
                result
                    .onSuccess {
                        suppressUnsavedNotice = true
                        phoneMessage = "Backup restored. Reopening Settings."
                        (context as? Activity)?.recreate()
                    }
                    .onFailure {
                        phoneMessage = "Backup restore failed. ${(it.message ?: "Try another file").trimEnd('.')}."
                    }
            }
            return
        }

        fields["xs"]?.takeIf { it.isNotBlank() }?.let { drafts.xs = it.trim() }
        fields["xu"]?.takeIf { it.isNotBlank() }?.let { drafts.xu = it.trim() }
        fields["xp"]?.takeIf { it.isNotEmpty() }?.let { drafts.xp = it }
        fields["m3u"]?.takeIf { it.isNotBlank() }?.let { drafts.m3u = it.trim() }
        fields["epg"]?.takeIf { it.isNotBlank() }?.let { drafts.epg = it.trim() }
        fields["su"]?.takeIf { it.isNotBlank() }?.let { drafts.su = it.trim() }
        fields["sm"]?.takeIf { it.isNotBlank() }?.let { drafts.sm = it.trim() }
        fields["js"]?.takeIf { it.isNotBlank() }?.let { drafts.js = it.trim() }
        fields["ju"]?.takeIf { it.isNotBlank() }?.let { drafts.ju = it.trim() }
        fields["jp"]?.takeIf { it.isNotEmpty() }?.let { drafts.jp = it }
        val live = listOf("xs", "xu", "xp", "m3u", "su", "sm", "epg").any { !fields[it].isNullOrBlank() }
        val library = !fields["js"].isNullOrBlank() && !fields["ju"].isNullOrBlank()
        val hasCustom = fields.containsKey("hidden") || fields.containsKey("locked") || fields.containsKey("strip") ||
            fields.containsKey("ha")
        val results = mutableListOf<String>()
        fun report(r: String) {
            results += r
            phoneMessage = results.joinToString(" ")
        }
        if (!live && !library && !hasCustom) {
            phoneMessage = "Nothing was filled in on the phone."
            return
        }
        phoneMessage = "Details received. Checking them now."
        // One after the other: the Jellyfin step starts from what the live step saved, so it
        // cannot write the old live login back over the new one.
        scope.launch {
            var current = latest
            if (hasCustom) {
                val hidden = fields["hidden"]?.trim()
                val locked = fields["locked"]?.trim()
                val strip = fields["strip"]?.let(::phoneBool)
                var webhook = fields["ha"]?.let(::normalizeWebhookUrl)
                if (webhook != null && !isWebhookUrl(webhook)) {
                    report("The Home Assistant webhook URL needs to start with http:// or https://, so it was not saved.")
                    webhook = null
                }
                if (hidden != null) onHiddenFilters(hidden)
                val merged = current.copy(
                    stripPrefixes = strip ?: current.stripPrefixes,
                    lockedFilters = locked ?: current.lockedFilters,
                    homeAssistantWebhook = webhook ?: current.homeAssistantWebhook
                )
                if (webhook != null) drafts.ha = webhook
                if (merged != current) {
                    onSave(merged)
                    current = merged
                }
                report("Customizations saved.")
            }
            if (live) checkLive(current, ::report)?.let { current = it }
            if (library) signIn(current, ::report)
        }
    }

    fun backupName(): String {
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
            .withZone(ZoneId.systemDefault())
            .format(Instant.now())
        return "cabletv-backup-$stamp.json"
    }

    val createBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) {
            backupMessage = "Backup cancelled."
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            backupBusy = true
            backupMessage = "Saving backup"
            val result = withContext(Dispatchers.IO) { runCatching { onBackupExport(uri) } }
            backupBusy = false
            backupMessage = result.fold(
                onSuccess = { "Backup saved." },
                onFailure = { "Backup failed. ${(it.message ?: "Try another file location").trimEnd('.')}." }
            )
        }
    }

    val restoreBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            backupMessage = "Restore cancelled."
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            backupBusy = true
            backupMessage = "Restoring backup"
            suppressUnsavedNotice = true
            val result = withContext(Dispatchers.IO) { runCatching { onBackupRestore(uri) } }
            backupBusy = false
            result
                .onSuccess {
                    backupMessage = "Backup restored. Reopening the app."
                    (context as? Activity)?.recreate()
                }
                .onFailure {
                    suppressUnsavedNotice = false
                    backupMessage = "Restore failed. ${(it.message ?: "Try another backup file").trimEnd('.')}."
                }
        }
    }

    // A link is refused here, before any request, so a bad address is a message rather than a crash.
    fun restoreFromLink(raw: String) {
        if (backupBusy) return
        val normalized = backupHttpUrl(raw.trim())
        if (normalized == null) {
            backupMessage = "The backup link needs to start with http:// or https://."
            return
        }
        scope.launch {
            backupBusy = true
            backupMessage = "Downloading backup"
            suppressUnsavedNotice = true
            val downloaded = withContext(Dispatchers.IO) { runCatching { downloadBackup(normalized) } }
            val downloadError = downloaded.exceptionOrNull()
            if (downloadError is CancellationException) throw downloadError
            if (downloadError != null) {
                backupBusy = false
                suppressUnsavedNotice = false
                backupMessage = "Download failed. ${friendlyError(downloadError)}"
                return@launch
            }
            val restored = withContext(Dispatchers.IO) {
                runCatching { onBackupRestoreJson(downloaded.getOrThrow()) }
            }
            val restoreError = restored.exceptionOrNull()
            if (restoreError is CancellationException) throw restoreError
            backupBusy = false
            if (restoreError == null) {
                backupMessage = "Backup restored. Reopening the app."
                (context as? Activity)?.recreate()
            } else {
                suppressUnsavedNotice = false
                backupMessage = "Restore failed. ${(restoreError.message ?: "Try another link").trimEnd('.')}."
            }
        }
    }

    fun phoneValues(): Map<String, String> = mapOf(
        "xs" to latest.xtreamServer,
        "xu" to latest.xtreamUser,
        "xp" to latest.xtreamPass,
        "m3u" to latest.m3uUrl,
        "epg" to latest.epgUrl,
        "su" to latest.stalkerUrl,
        "sm" to latest.stalkerMac,
        "js" to latest.jellyfinServer,
        "hidden" to hiddenFilters,
        "locked" to latest.lockedFilters,
        "strip" to if (latest.stripPrefixes) "1" else "0",
        "ha" to latest.homeAssistantWebhook
    )

    val listRequesters = remember { SettingsPane.entries.associateWith { FocusRequester() } }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { listRequesters.getValue(pane).requestFocus() }
    }

    // These panes can list thousands of groups, so they scroll as lazy lists of their own.
    val lazyPane = pane == SettingsPane.Channels || pane == SettingsPane.Lock
    // Back leaves one channel's settings before it leaves the page.
    var arrangingChannel by remember { mutableStateOf(false) }
    LaunchedEffect(pane) {
        if (pane != SettingsPane.Channels) arrangingChannel = false
    }

    TabScaffold(Tab.Settings, nav, modifier = Modifier.background(Tv.Bg), backEnabled = !narrowOpen && !arrangingChannel) { narrow ->
        val side = gutter(narrow)
        // Sideways on a phone the list is already in view, so Back leaves Settings.
        BackHandler(enabled = narrowOpen && (narrow || touch)) { if (narrow) narrowOpen = false else nav.back() }
        BackHandler(enabled = arrangingChannel) { arrangingChannel = false }

        val paneContent: @Composable ColumnScope.() -> Unit = {
            when (pane) {
                SettingsPane.Phone -> PhonePane(
                    message = phoneMessage,
                    currentValues = { phoneValues() },
                    backupJson = onBackupExportJson,
                    onReceived = { fromPhone(it) },
                    pairedPhones = pairedPhones,
                    onRemovePhone = onRemovePhone
                )
                SettingsPane.Picture -> PicturePane()
                SettingsPane.Live -> LivePane(settings, channelCount, drafts, liveBusy, liveMessage, guideRefreshing, onRefreshGuide, onSave = { saveLive() }, onSignOut = {
                    onSave(settings.copy(xtreamServer = "", xtreamUser = "", xtreamPass = "", m3uUrl = "", epgUrl = "", stalkerUrl = "", stalkerMac = "", subscriptionExpiryMs = 0L))
                    drafts.xs = ""; drafts.xu = ""; drafts.xp = ""; drafts.m3u = ""; drafts.epg = ""; drafts.su = ""; drafts.sm = ""
                    liveMessage = "Signed out of live TV."
                })
                SettingsPane.Library -> LibraryPane(jellyfinSignedIn, drafts, libraryBusy, libraryMessage, onSave = { saveLibrary() }, onSignOut = {
                    onJellyfinSave(settings.copy(jellyfinToken = "", jellyfinUserId = ""))
                    libraryMessage = "Signed out of Jellyfin for this profile."
                }, nextUpDays = settings.jellyfinNextUpDays, onNextUpDays = { onJellyfinSave(settings.copy(jellyfinNextUpDays = it)) })
                SettingsPane.Channels -> ChannelsPane(
                    settings, allChannels, hiddenFilters, onHiddenFilters, onSave, arrangingChannel
                ) { arrangingChannel = it }
                SettingsPane.Profiles -> ProfilesPane(profiles, activeProfileId, onSwitchProfile, onAddProfile, onRemoveProfile, showToast)
                SettingsPane.Lock -> LockPane(pinSet, onSetPin, onRemovePin, settings, allChannels, vodCategories, onSave)
                SettingsPane.Recordings -> RecordingsPane(listRequesters.getValue(SettingsPane.Recordings))
                SettingsPane.HomeAssistant -> HomeAssistantPane(settings, drafts, onSave)
                SettingsPane.Backup -> BackupPane(
                    busy = backupBusy,
                    message = backupMessage,
                    onBackup = { if (!backupBusy) createBackup.launch(backupName()) },
                    onRestore = { if (!backupBusy) restoreBackup.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    onRestoreLink = { restoreFromLink(it) }
                )
                SettingsPane.Updates -> UpdatesPane(update, updateMessage, updateChecking, updateInstalling, onCheckUpdate, onInstallUpdate, lastCrash, onClearCrash)
            }
        }

        if (narrow) {
            if (!narrowOpen) {
                Column(Modifier.fillMaxSize().padding(top = underTabs(60.dp)).padding(horizontal = side).verticalScroll(rememberScrollState())) {
                    panes.forEach { p ->
                        PaneListItem(p, selected = false, Modifier.focusRequester(listRequesters.getValue(p))) {
                            pane = p
                            narrowOpen = true
                        }
                    }
                }
            } else {
                key(pane) {
                    Column(Modifier.fillMaxSize().padding(top = if (touch) 0.dp else 60.dp)) {
                        if (touch) {
                            PaneHeader(if (arrangingChannel) "One channel" else pane.label) {
                                if (arrangingChannel) arrangingChannel = false else narrowOpen = false
                            }
                        }
                        Column(
                            Modifier
                                .fillMaxSize()
                                .padding(horizontal = side)
                                .then(if (lazyPane) Modifier else Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp))
                        ) {
                            CompositionLocalProvider(LocalPaneTitled provides touch) { paneContent() }
                        }
                    }
                }
            }
        } else {
            val end = if (touch) 16.dp else side
            Row(Modifier.fillMaxSize().padding(top = if (touch) 0.dp else 62.dp)) {
                Column(
                    Modifier
                        .padding(start = if (touch) 8.dp else side - 12.dp)
                        .width(if (touch) 230.dp else 262.dp)
                        // Sideways on a phone the list is taller than the screen.
                        .then(if (touch) Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp) else Modifier)
                        .focusProperties { enter = { listRequesters.getValue(pane) } }
                        .focusGroup(),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    panes.forEach { p ->
                        PaneListItem(
                            p,
                            selected = p == pane,
                            modifier = Modifier.focusRequester(listRequesters.getValue(p)),
                            onFocus = { pane = p }
                        ) {
                            pane = p
                            // OK on a section moves into it. A tap already shows it, and it stays open when the phone turns upright.
                            if (touch) narrowOpen = true else focusManager.moveFocus(FocusDirection.Right)
                        }
                    }
                }
                Spacer(Modifier.width(22.dp))
                key(pane) {
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .focusProperties {
                                exit = { dir -> if (dir == FocusDirection.Left) listRequesters.getValue(pane) else FocusRequester.Default }
                            }
                            .focusGroup()
                            .then(
                                if (lazyPane) Modifier.padding(end = end)
                                else Modifier.verticalScroll(rememberScrollState()).padding(end = end, bottom = 24.dp)
                            )
                            .padding(top = if (touch) 12.dp else 0.dp)
                    ) {
                        paneContent()
                    }
                }
            }
        }
    }
}

/** True on a phone where the section's name is already in the header above it, so the section does not repeat it. */
internal val LocalPaneTitled = staticCompositionLocalOf { false }

/** The top of an open section on a phone: a back arrow to the list, and the section's name. */
@Composable
private fun PaneHeader(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Focusable(onClick = onBack, modifier = Modifier.size(TouchTarget), shape = CircleShape, contentAlignment = Alignment.Center) {
            Icon(TvIcons.Back, contentDescription = "Back", modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.width(4.dp))
        Text(title, style = TvType.Headline, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PaneListItem(p: SettingsPane, selected: Boolean, modifier: Modifier, onFocus: (() -> Unit)? = null, onClick: () -> Unit) {
    Focusable(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(if (LocalTouch.current) 52.dp else 42.dp),
        shape = RoundedCornerShape(10.dp),
        color = if (selected) Tv.Surface2 else Color.Transparent,
        onFocus = { if (it) onFocus?.invoke() },
        contentAlignment = Alignment.CenterStart
    ) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(p.icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = if (LocalFocused.current) Tv.FocusInk else Tv.Ink2)
            Spacer(Modifier.width(12.dp))
            Text(p.label, style = TvType.BodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun PaneTitle(title: String, lead: String) {
    if (!LocalPaneTitled.current) {
        Text(title, style = TvType.Headline)
        Spacer(Modifier.height(4.dp))
    }
    Text(lead, style = TvType.Small, color = Tv.Ink2, modifier = Modifier.widthIn(max = 560.dp))
    Spacer(Modifier.height(14.dp))
}

@Composable
private fun Message(text: String?) {
    if (text == null) return
    Text(text, style = TvType.SmallStrong, color = Tv.Ink2, modifier = Modifier.padding(top = 10.dp).widthIn(max = 560.dp))
}

@Composable
private fun PhonePane(
    message: String?,
    currentValues: () -> Map<String, String>,
    backupJson: () -> String,
    onReceived: (Map<String, String>) -> Unit,
    pairedPhones: List<PairedPhone>?,
    onRemovePhone: (String) -> Unit
) {
    PaneTitle(
        "Set up with your phone",
        "Typing with a remote is slow. Show a code, scan it, and manage setup, customizations, and backups from your phone."
    )
    PhoneSignInPanel(autoStart = false, onReceived = onReceived, currentValues = currentValues, backupJson = backupJson)
    Message(message)
    if (pairedPhones != null) PairedPhonesSection(pairedPhones, onRemovePhone)
}

/**
 * The phones that can control this TV, each with a Remove button. Removing one takes effect at
 * once: its open connections close and it has to pair again. The highlight moves to the next
 * phone, since the row it was on is gone.
 */
@Composable
private fun PairedPhonesSection(phones: List<PairedPhone>, onRemove: (String) -> Unit) {
    Spacer(Modifier.height(24.dp))
    Text("Paired phones", style = TvType.Headline)
    Spacer(Modifier.height(8.dp))
    if (phones.isEmpty()) {
        Text(
            "No phones paired yet. Open Cable TV on your phone to pair it.",
            style = TvType.Small,
            color = Tv.Ink2,
            modifier = Modifier.widthIn(max = 560.dp)
        )
        return
    }
    val rowFocus = remember { mutableMapOf<String, FocusRequester>() }
    var focusAfterRemove by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(focusAfterRemove) {
        val id = focusAfterRemove ?: return@LaunchedEffect
        withFrameNanos { }
        runCatching { rowFocus[id]?.requestFocus() }
        focusAfterRemove = null
    }
    val dateFormat = remember { DateTimeFormatter.ofPattern("d MMM yyyy").withZone(ZoneId.systemDefault()) }
    Column(Modifier.widthIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        phones.forEachIndexed { i, phone ->
            key(phone.fingerprint) {
                val requester = rowFocus.getOrPut(phone.fingerprint) { FocusRequester() }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Tv.Surface)
                        .padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(phone.name.ifBlank { "Phone" }, style = TvType.BodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (phone.pairedAt > 0L) {
                            Text("Paired ${dateFormat.format(Instant.ofEpochMilli(phone.pairedAt))}", style = TvType.Caption, color = Tv.Ink3)
                        }
                    }
                    PillButton("Remove", {
                        focusAfterRemove = (phones.getOrNull(i + 1) ?: phones.getOrNull(i - 1))?.fingerprint
                        onRemove(phone.fingerprint)
                    }, modifier = Modifier.focusRequester(requester))
                }
            }
        }
    }
}

@Composable
private fun LivePane(
    settings: Settings,
    channelCount: Int,
    drafts: Drafts,
    busy: Boolean,
    message: String?,
    guideRefreshing: Boolean,
    onRefreshGuide: () -> Unit,
    onSave: () -> Unit,
    onSignOut: () -> Unit
) {
    PaneTitle("Live TV", "Your TV provider login. Channels come from here. If your provider gave you a separate guide link, paste it in Guide URL. A full playlist link pasted into Server fills in the username and password.")
    if (settings.hasLiveSource) {
        StatusChip(if (channelCount > 0) "Connected · $channelCount channels" else "Connected", ok = true)
    } else {
        StatusChip("Not set up", ok = false)
    }
    Spacer(Modifier.height(12.dp))
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SettingsField("Server", drafts.xs, placeholder = "http://example.com:8080", display = ::displayHost) { drafts.xs = it }
        SettingsField("Username", drafts.xu, display = ::maskedLogin) { drafts.xu = it }
        SettingsField("Password", drafts.xp, secret = true) { drafts.xp = it }
        SettingsField("Playlist link", drafts.m3u, placeholder = "Optional, kept alongside a login", display = ::displayHost) { drafts.m3u = it }
        SettingsField("Guide URL", drafts.epg, placeholder = "https://example.com/epg.xml", display = ::displayHost) { drafts.epg = it }
        SettingsField("Stalker portal", drafts.su, placeholder = "http://portal.example/stalker_portal", display = ::displayHost) { drafts.su = it }
        SettingsField("MAC address", drafts.sm, placeholder = "00:1A:79:00:00:00") { drafts.sm = it }
    }
    if (settings.subscriptionExpiryMs > 0L && settings.hasXtream) {
        Spacer(Modifier.height(8.dp))
        val ended = settings.subscriptionExpiryMs < System.currentTimeMillis()
        Text(
            (if (ended) "Subscription ended " else "Subscription until ") + expiryLabel(settings.subscriptionExpiryMs),
            style = TvType.Small,
            color = Tv.Ink2
        )
    }
    Spacer(Modifier.height(14.dp))
    ButtonRow {
        PillButton(if (busy) "Checking" else "Check and save", onSave, icon = TvIcons.Check, enabled = !busy)
        if (settings.hasLiveSource) ConfirmButton("Sign out", if (LocalTouch.current) "Tap again to sign out" else "Press again to sign out", onSignOut)
    }
    if (settings.hasLiveSource) {
        Spacer(Modifier.height(10.dp))
        PillButton(
            if (guideRefreshing) "Refreshing" else "Refresh guide",
            onRefreshGuide,
            icon = TvIcons.Replay,
            enabled = !guideRefreshing
        )
    }
    Message(message)
}

@Composable
private fun LibraryPane(
    signedIn: Boolean,
    drafts: Drafts,
    busy: Boolean,
    message: String?,
    onSave: () -> Unit,
    onSignOut: () -> Unit,
    nextUpDays: Int,
    onNextUpDays: (Int) -> Unit
) {
    PaneTitle("Movies & Shows", "Add your Jellyfin server to see your own library. Movies and shows from your TV provider appear on their own.")
    if (signedIn) StatusChip("Signed in to Jellyfin", ok = true) else StatusChip("Jellyfin is not set up", ok = false)
    Spacer(Modifier.height(12.dp))
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SettingsField("Jellyfin server", drafts.js, placeholder = "http://192.168.1.20:8096", display = ::displayHost) { drafts.js = it }
        SettingsField("Username", drafts.ju, placeholder = if (signedIn) "Only to sign in again" else "", display = ::maskedLogin) { drafts.ju = it }
        SettingsField("Password", drafts.jp, secret = true, placeholder = "Used once, never stored") { drafts.jp = it }
    }
    Spacer(Modifier.height(14.dp))
    ButtonRow {
        PillButton(if (busy) "Signing in" else "Sign in", onSave, icon = TvIcons.Check, enabled = !busy)
        if (signedIn) ConfirmButton("Sign out", if (LocalTouch.current) "Tap again to sign out" else "Press again to sign out", onSignOut)
    }
    Message(message)
    if (signedIn) {
        Spacer(Modifier.height(18.dp))
        SectionLabel("Next up")
        // Saves as soon as it changes, like the other settings on this page.
        CycleRow(
            "Look back",
            nextUpLabel(nextUpDays),
            "Shows watched within this long stay in the Next up row on Home."
        ) {
            val at = NEXT_UP_CHOICES.indexOf(nextUpDays)
            onNextUpDays(NEXT_UP_CHOICES[(if (at < 0) 0 else at + 1) % NEXT_UP_CHOICES.size])
        }
        Spacer(Modifier.height(18.dp))
        SectionLabel("Skipping")
        SettingsNote("For titles where your Jellyfin server has marked these parts. Applies to everyone on this ${if (LocalTouch.current) "phone" else "TV"}.")
        val context = LocalContext.current
        val vodPrefs = remember { VodPrefs(context) }
        SegmentKind.entries.forEach { kind ->
            var action by remember { mutableStateOf(vodPrefs.segmentAction(kind)) }
            CycleRow(kind.label, action.label) {
                action = action.next()
                vodPrefs.saveSegmentAction(kind, action)
            }
        }
    }
}

/** The Next Up windows the setting cycles through. Zero means no limit. */
private val NEXT_UP_CHOICES = listOf(7, 30, 90, 0)

private fun nextUpLabel(days: Int): String = when {
    days <= 0 -> "No limit"
    days == 1 -> "1 day"
    else -> "$days days"
}

@Composable
private fun ChannelsPane(
    settings: Settings,
    allChannels: List<LiveChannel>,
    hiddenFilters: String,
    onHiddenFilters: (String) -> Unit,
    onSave: (Settings) -> Unit,
    arranging: Boolean,
    onArranging: (Boolean) -> Unit
) {
    val player = rememberPlayerOptionsEditor()
    var query by rememberSaveable { mutableStateOf("") }
    var pickedId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(arranging) {
        if (!arranging) pickedId = null
    }
    val picked = allChannels.firstOrNull { it.id == pickedId }
    val hidden = remember(hiddenFilters) { hiddenFilters.split(',').map { it.trim().uppercase() }.filter { it.isNotEmpty() }.toSet() }
    fun toggle(term: String) {
        val set = hidden.toMutableSet()
        if (!set.remove(term)) set.add(term)
        onHiddenFilters(set.joinToString(","))
    }
    // Worked out once per channel list. Groups that differ only in case share one switch,
    // since hiding matches either.
    val filters = remember(allChannels) {
        val (prefixes, categories) = channelFilters(allChannels)
        prefixes to categories.groupBy { it.term }.map { (term, same) -> ChannelFilter(term, same.first().label, same.sumOf { it.count }) }
    }
    val (prefixes, categories) = filters
    // A lazy list, so a provider with a thousand groups does not compose them all at once.
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        val open = picked
        if (open != null) {
            item(key = "one-channel") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PaneTitle("One channel", "Hide it, block it, move it, put it in a group, or give it a guide id.")
                    ChannelEditor(open, allChannels, player) { onArranging(false) }
                }
            }
            return@LazyColumn
        }
        item(key = "title") {
            Column { PaneTitle("Channel list", "Hidden groups are for this profile. A new profile starts from the list saved here the first time.") }
        }
        item(key = "find") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionLabel("One channel", Modifier.padding(top = 4.dp, bottom = 2.dp))
                if (allChannels.isEmpty()) {
                    SettingsNote("Connect live TV to hide, block, move, or group one channel.")
                } else {
                    SettingsNote("Type a name, a group, or a channel number.")
                    SettingsField("Find a channel", query, placeholder = "Name, group, or number", keyboard = KeyboardType.Text) { query = it }
                }
            }
        }
        if (allChannels.isNotEmpty()) {
            val trimmed = query.trim()
            val tooShort = trimmed.isNotEmpty() && trimmed.length < 2 && trimmed.toIntOrNull() == null
            val matches = channelMatches(allChannels, query, 41)
            val shown = matches.take(40)
            if (tooShort) {
                item(key = "find-short") { Message("Type at least two letters, or a channel number.") }
            } else if (trimmed.isNotEmpty() && shown.isEmpty()) {
                item(key = "find-none") { Message("No channel matches.") }
            }
            itemsIndexed(shown, key = { index, ch -> "find:$index:${ch.id}" }) { _, ch ->
                ChannelPickRow(ch, ch.id in player.options.hiddenIds, ch.id in player.options.blockedIds) {
                    pickedId = ch.id
                    onArranging(true)
                }
            }
            if (matches.size > 40) {
                item(key = "find-more") { Message("Keep typing to see a shorter list.") }
            }
        }
        item(key = "player") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionLabel("Names", Modifier.padding(top = 12.dp, bottom = 2.dp))
                SettingsNote("Extra prefixes and suffixes to remove, separated by commas.")
                SettingsField("Extra prefixes", player.options.namePrefixes, placeholder = "US:, UK:") { text ->
                    player.update { it.copy(namePrefixes = text) }
                }
                SettingsField("Extra suffixes", player.options.nameSuffixes, placeholder = "| HD, | FHD") { text ->
                    player.update { it.copy(nameSuffixes = text) }
                }
                SectionLabel("Logos", Modifier.padding(top = 12.dp, bottom = 2.dp))
                SettingsField("Logos folder", player.options.logoFolder, placeholder = "Folder of picture files") { text ->
                    player.update { it.copy(logoFolder = text) }
                }
                LogoPriorityRow(player.options.logoPriority) { priority ->
                    player.update { it.copy(logoPriority = priority) }
                }
                SectionLabel("Guide", Modifier.padding(top = 12.dp, bottom = 2.dp))
                SettingsNote("The offset is in minutes, up to 12 hours either way. A negative number means the guide is ahead. 0 days or 0 hours means automatic.")
                IntSetting("Guide time offset", player.options.epgOffsetMinutes, "Minutes", -720..720) { n ->
                    player.update { it.copy(epgOffsetMinutes = n) }
                }
                IntSetting("Days to keep", player.options.epgPastDays, "0 means automatic", 0..14) { n ->
                    player.update { it.copy(epgPastDays = n) }
                }
                IntSetting("Update every", player.options.epgUpdateHours, "Hours. 0 means automatic", 0..168) { n ->
                    player.update { it.copy(epgUpdateHours = n) }
                }
                SwitchRow("Update the guide when the app opens", null, player.options.epgUpdateOnStart) {
                    player.update { it.copy(epgUpdateOnStart = !it.epgUpdateOnStart) }
                }
                SectionLabel("On screen", Modifier.padding(top = 12.dp, bottom = 2.dp))
                SwitchRow("Open the last channel", null, player.options.openLastChannel) {
                    player.update { it.copy(openLastChannel = !it.openLastChannel) }
                }
                SwitchRow("Show channel numbers", null, player.options.showChannelNumbers) {
                    player.update { it.copy(showChannelNumbers = !it.showChannelNumbers) }
                }
                SwitchRow("Show channel names", null, player.options.showChannelNames) {
                    player.update { it.copy(showChannelNames = !it.showChannelNames) }
                }
                SwitchRow("Show the catch-up mark", null, player.options.showCatchupMark) {
                    player.update { it.copy(showCatchupMark = !it.showCatchupMark) }
                }
                SwitchRow("Two-line names", null, player.options.twoLineNames) {
                    player.update { it.copy(twoLineNames = !it.twoLineNames) }
                }
                SwitchRow("Two-line programme titles", null, player.options.twoLineTitles) {
                    player.update { it.copy(twoLineTitles = !it.twoLineTitles) }
                }
                SwitchRow("Sort channels by how often they are watched", null, player.options.sortByWatchTime) {
                    player.update { it.copy(sortByWatchTime = !it.sortByWatchTime) }
                }
            }
        }
        if (allChannels.isEmpty()) {
            item(key = "empty") { Message("Connect live TV to choose which groups show.") }
        } else {
            if (prefixes.isNotEmpty()) {
                item(key = "countries") { SectionLabel("Countries to show", Modifier.padding(top = 12.dp, bottom = 2.dp)) }
                items(prefixes, key = { "p:" + it.term }) { f ->
                    SwitchRow(f.label, channelCount(f.count), f.term !in hidden) { toggle(f.term) }
                }
            }
            if (categories.isNotEmpty()) {
                item(key = "groups") { SectionLabel("Groups to show", Modifier.padding(top = 12.dp, bottom = 2.dp)) }
                items(categories, key = { "g:" + it.term }) { f ->
                    SwitchRow(f.label, channelCount(f.count), f.term !in hidden) { toggle(f.term) }
                }
            }
        }
    }
}

@Composable
private fun ChannelPickRow(channel: LiveChannel, hidden: Boolean, blocked: Boolean, onPick: () -> Unit) {
    val marks = listOfNotNull(if (hidden) "Hidden" else null, if (blocked) "Blocked" else null).joinToString(", ")
    Focusable(
        onClick = onPick,
        modifier = Modifier.fillMaxWidth().heightIn(min = tapHeight(44.dp)),
        shape = RoundedCornerShape(10.dp),
        color = Tv.Surface,
        contentAlignment = Alignment.CenterStart
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${channel.number}", style = TvType.SmallStrong, modifier = Modifier.width(52.dp), maxLines = 1)
            Text(
                channel.name,
                style = TvType.BodyStrong,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (marks.isNotEmpty()) {
                Spacer(Modifier.width(12.dp))
                Text(marks, style = TvType.Caption, color = ink3, maxLines = 1)
            }
        }
    }
}

@Composable
private fun ProfilesPane(
    profiles: List<Profile>,
    activeId: String,
    onSwitch: (String) -> Unit,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
    showToast: (String) -> Unit
) {
    PaneTitle("Profiles", "Each person gets their own favorites, recently watched channels and resume points. ${if (LocalTouch.current) "Switch here, or from the circle at the top of Home." else "Switch from the name at the top right."}")
    var newName by remember { mutableStateOf("") }
    val rowFocus = remember { mutableMapOf<String, FocusRequester>() }
    // A removed row takes the highlight with it, so it moves to the profile next to it.
    var focusAfterRemove by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(focusAfterRemove) {
        val id = focusAfterRemove ?: return@LaunchedEffect
        withFrameNanos { }
        runCatching { rowFocus[id]?.requestFocus() }
        focusAfterRemove = null
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        profiles.forEachIndexed { i, p ->
            key(p.id) {
                val requester = rowFocus.getOrPut(p.id) { FocusRequester() }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Focusable(
                        onClick = {
                            onSwitch(p.id)
                            showToast("Switched to ${p.name}")
                        },
                        modifier = Modifier.weight(1f).height(tapHeight(46.dp)).focusRequester(requester),
                        shape = RoundedCornerShape(10.dp),
                        color = Tv.Surface,
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Avatar(p.name, Modifier.size(26.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(p.name, style = TvType.BodyStrong, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (p.id == activeId) "Watching now" else if (LocalTouch.current) "Switch" else "Switch to this profile", style = TvType.Caption, color = ink3)
                        }
                    }
                    if (p.id != ProfileStore.DEFAULT_ID) {
                        ConfirmButton("Remove", if (LocalTouch.current) "Tap again" else "Press again", {
                            focusAfterRemove = (profiles.getOrNull(i + 1) ?: profiles.getOrNull(i - 1))?.id
                            onRemove(p.id)
                        })
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(16.dp))
    SettingsField("New profile name", newName, keyboard = KeyboardType.Text) { newName = it }
    Spacer(Modifier.height(10.dp))
    PillButton("Add profile", {
        onAdd(newName)
        showToast("Added ${newName.trim()}")
        newName = ""
    }, icon = TvIcons.Plus, enabled = newName.isNotBlank())
}

/** One switch in the Lock pane. [term] is what gets stored and matched. */
private class LockGroup(val term: String, val label: String, val sub: String)

/**
 * Live groups and movie and show categories, one switch per name whatever its case, sorted.
 * A blank group is "Other", the way the lock matches it.
 */
private fun lockGroups(channels: List<LiveChannel>, vodCategories: List<String>): List<LockGroup> {
    class Seen(val label: String, var live: Boolean, var vod: Boolean)
    val byTerm = LinkedHashMap<String, Seen>()
    fun add(name: String, live: Boolean) {
        val label = name.trim().ifBlank { "Other" }
        val seen = byTerm.getOrPut(label.uppercase()) { Seen(label, live = false, vod = false) }
        if (live) seen.live = true else seen.vod = true
    }
    channels.forEach { add(it.group, live = true) }
    vodCategories.forEach { add(it, live = false) }
    return byTerm.map { (term, seen) ->
        val sub = when {
            seen.live && seen.vod -> "Channels, movies and shows"
            seen.vod -> "Movies and shows"
            else -> "Channels"
        }
        LockGroup(term, seen.label, sub)
    }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
}

@Composable
private fun LockPane(
    pinSet: Boolean,
    onSetPin: () -> Unit,
    onRemovePin: () -> Unit,
    settings: Settings,
    allChannels: List<LiveChannel>,
    vodCategories: List<String>,
    onSave: (Settings) -> Unit
) {
    val player = rememberPlayerOptionsEditor()
    val locked = settings.lockedTerms.toSet()
    val groups = remember(allChannels, vodCategories) { lockGroups(allChannels, vodCategories) }
    // A lazy list, so a provider with a thousand groups does not compose them all at once.
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "head") {
            Column {
                PaneTitle("Parental lock", "The PIN opens Settings. Groups marked below also need it before they play. Choose how long one correct PIN keeps them open.")
                if (pinSet) StatusChip("On. Settings and locked groups need the PIN.", ok = true) else StatusChip("Off. Anyone can open Settings.", ok = false)
                Spacer(Modifier.height(14.dp))
                ButtonRow {
                    if (pinSet) {
                        PillButton("Change PIN", onSetPin, icon = TvIcons.Lock)
                        PillButton("Turn off", onRemovePin)
                    } else {
                        PillButton("Set a PIN", onSetPin, icon = TvIcons.Lock)
                    }
                }
                Spacer(Modifier.height(14.dp))
                PinGraceRow(player.options.pinGrace) { grace ->
                    player.update { it.copy(pinGrace = grace) }
                }
            }
        }
        if (pinSet && groups.isNotEmpty()) {
            item(key = "label") { SectionLabel("Need a PIN", Modifier.padding(top = 12.dp, bottom = 2.dp)) }
            items(groups, key = { it.term }) { g ->
                SwitchRow(g.label, g.sub, g.term in locked) {
                    val set = settings.lockedTerms.toMutableSet()
                    if (!set.remove(g.term)) set.add(g.term)
                    onSave(settings.copy(lockedFilters = set.joinToString(",")))
                }
            }
        }
    }
}

@Composable
private fun BackupPane(
    busy: Boolean,
    message: String?,
    onBackup: () -> Unit,
    onRestore: () -> Unit,
    onRestoreLink: (String) -> Unit
) {
    var link by rememberSaveable { mutableStateOf("") }
    PaneTitle(
        "Backup & restore",
        "Save all settings to a file and bring them back later, including logins, profiles, favorites and resume points."
    )
    Text(
        "Keep backups private. They include login details and access tokens.",
        style = TvType.Small,
        color = Tv.Ink2,
        modifier = Modifier.widthIn(max = 560.dp)
    )
    Spacer(Modifier.height(14.dp))
    ButtonRow {
        PillButton(if (busy) "Working" else "Backup now", onBackup, icon = TvIcons.Download, enabled = !busy)
        PillButton(if (busy) "Working" else "Restore backup", onRestore, icon = TvIcons.Check, enabled = !busy)
    }
    Spacer(Modifier.height(14.dp))
    SettingsNote("Paste a link that starts with http:// or https://. The backup is downloaded and restored here.")
    Spacer(Modifier.height(8.dp))
    SettingsField("Backup link", link, placeholder = "https://example.com/backup.json", display = ::displayHost) { link = it }
    Spacer(Modifier.height(10.dp))
    PillButton(if (busy) "Working" else "Restore from link", { onRestoreLink(link) }, icon = TvIcons.Download, enabled = !busy)
    Message(message)
}

/** http:// or https://, with the scheme in lower case. Anything else is refused. */
private fun backupHttpUrl(url: String): String? = when {
    url.startsWith("https://", ignoreCase = true) -> "https://" + url.substring(8)
    url.startsWith("http://", ignoreCase = true) -> "http://" + url.substring(7)
    else -> null
}

private fun downloadBackup(url: String): String {
    val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .build()
    val request = Request.Builder().url(url).header("User-Agent", "CableTV").build()
    http.newCall(request).execute().use { response ->
        if (!response.isSuccessful) error("The link answered with error ${response.code}.")
        val text = response.body?.string().orEmpty()
        if (text.isBlank()) error("The link did not include a backup.")
        return text
    }
}

@Composable
private fun RecordingsPane(fallbackFocus: FocusRequester) {
    val context = LocalContext.current
    val player = rememberPlayerOptionsEditor()
    // A damaged recordings file must not take the pane down with it.
    fun load(): List<Recording> = runCatching { RecordingStore(context.filesDir).list() }.getOrDefault(emptyList())
    fun loadScheduled(): List<ScheduledRecording> = runCatching {
        notStartedYet(RecordingStore(context.filesDir).schedule(), System.currentTimeMillis())
    }.getOrDefault(emptyList())
    var items by remember { mutableStateOf(load()) }
    var scheduled by remember { mutableStateOf(loadScheduled()) }
    var recordingNow by remember { mutableStateOf(RecordingService.isBusy()) }
    var recordingTitle by remember { mutableStateOf(if (recordingNow) RecordingService.currentTitle() else null) }
    var stopFocused by remember { mutableStateOf(false) }
    val firstDelete = remember { FocusRequester() }
    // The running recording is checked about once a second while this pane is open.
    LaunchedEffect(Unit) {
        while (true) {
            val busy = RecordingService.isBusy()
            recordingTitle = if (busy) RecordingService.currentTitle() else null
            // A scheduled recording leaves this list once its start has passed, so the list is read each tick.
            scheduled = loadScheduled()
            if (recordingNow && !busy) {
                // It just finished, so its file is in the list now. The Stop button goes away.
                val hadFocus = stopFocused
                recordingNow = false
                items = load()
                scheduled = loadScheduled()
                if (hadFocus) {
                    withFrameNanos { }
                    if (runCatching { firstDelete.requestFocus() }.isFailure) runCatching { fallbackFocus.requestFocus() }
                }
            } else {
                recordingNow = busy
            }
            delay(1000)
        }
    }
    PaneTitle("Recordings", "One recording at a time. A scheduled one starts while the app is open, and the file stays if you leave the picture. A provider that allows one connection may stop live TV while this runs.")
    if (recordingNow) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusChip(recordingTitle?.let { "Recording now: $it" } ?: "Recording now", ok = true, modifier = Modifier.weight(1f, fill = false))
            PillButton("Stop recording", { RecordingService.stop(context) }, onFocus = { stopFocused = it })
        }
        Spacer(Modifier.height(14.dp))
    }
    Column(Modifier.padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionLabel("Timing")
        SettingsNote("Minutes. Starting early can be up to 30, and stopping late up to 60. A blank folder uses the app's private folder. A recording still needs the app open.")
        IntSetting("Start early", player.options.recordPadStartMin, "Minutes", 0..30) { n ->
            player.update { it.copy(recordPadStartMin = n) }
        }
        IntSetting("Stop late", player.options.recordPadEndMin, "Minutes", 0..60) { n ->
            player.update { it.copy(recordPadEndMin = n) }
        }
        SettingsField("Recordings folder", player.options.recordingsFolder, placeholder = "App's private folder") { text ->
            player.update { it.copy(recordingsFolder = text) }
        }
    }
    Column(Modifier.padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionLabel("Reminders")
        val device = if (LocalTouch.current) "phone" else "box"
        SettingsNote("A reminder only appears while the app is open. Waking the device keeps the $device from sleeping while the reminder is on screen.")
        IntSetting("Remind before", player.options.remindLeadMin, "Minutes", 1..120) { n ->
            player.update { it.copy(remindLeadMin = n) }
        }
        IntSetting("Reminder stays", player.options.reminderPopupSec, "Seconds", 5..120) { n ->
            player.update { it.copy(reminderPopupSec = n) }
        }
        SwitchRow("Keep the $device awake", "While the reminder is showing", player.options.reminderWakesDevice) {
            player.update { it.copy(reminderWakesDevice = !it.reminderWakesDevice) }
        }
    }
    // Scheduled recordings that have not started. Each can be cancelled here before it starts.
    if (scheduled.isNotEmpty()) {
        SectionLabel("Scheduled")
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            scheduled.forEach { item ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(item.title, style = TvType.BodyStrong, maxLines = 1)
                        Text("${item.channelName}, from ${formatTime(item.start)}", style = TvType.Caption, color = Tv.Ink3)
                    }
                    PillButton("Cancel", {
                        runCatching { RecordingStore(context.filesDir).removeSchedule(item.id) }
                        scheduled = loadScheduled()
                    })
                }
            }
        }
        Spacer(Modifier.height(14.dp))
    }
    if (items.isEmpty()) {
        if (!recordingNow && scheduled.isEmpty()) Message("Nothing recorded yet. Pick a show in the guide and choose Record.")
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEachIndexed { i, item ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(item.title, style = TvType.BodyStrong, maxLines = 1)
                    Text(item.channelName, style = TvType.Caption, color = Tv.Ink3)
                }
                PillButton("Delete", {
                    runCatching { RecordingStore(context.filesDir).delete(item.id) }
                    items = load()
                }, modifier = if (i == 0) Modifier.focusRequester(firstDelete) else Modifier)
            }
        }
    }
}

/**
 * Where this TV tells Home Assistant what is playing, and the links Home Assistant can open.
 * The webhook URL is easier to paste from the phone setup page than to type with a remote.
 */
@Composable
private fun HomeAssistantPane(settings: Settings, drafts: Drafts, onSave: (Settings) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val device = remember { tvDeviceName(context) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val connected = settings.homeAssistantWebhook.isNotBlank()

    // The typed address with http:// added when it has no scheme, or null after saying what is wrong.
    fun typedUrl(): String? {
        val url = normalizeWebhookUrl(drafts.ha)
        if (!isWebhookUrl(url)) {
            message = "The webhook URL needs to start with http:// or https://."
            return null
        }
        return url
    }

    fun save() {
        val url = typedUrl() ?: return
        drafts.ha = url
        onSave(settings.copy(homeAssistantWebhook = url))
        message = if (url.isEmpty()) "Saved. Home Assistant is no longer told what is playing." else "Saved."
    }

    fun sendTest() {
        val url = typedUrl() ?: return
        if (url.isEmpty()) {
            message = "Enter the webhook URL first."
            return
        }
        val bodies = HomeAssistantReporter.snapshot()
        busy = true
        message = "Sending"
        scope.launch {
            // What is on screen, then the favorites. The first answer that is not a success is the one shown.
            val result = withContext(Dispatchers.IO) {
                val results = bodies.map { HomeAssistantReporter.sendNow(url, it) }
                results.firstOrNull { r -> (r.getOrNull() ?: 0) !in 200..299 } ?: results.first()
            }
            busy = false
            message = result.fold(
                onSuccess = { code ->
                    if (code in 200..299) "Sent, and Home Assistant answered. Check that your automation ran."
                    else "Home Assistant answered with error $code. Check the address."
                },
                onFailure = { "Home Assistant did not answer. ${friendlyError(it)}" }
            )
        }
    }

    val touch = LocalTouch.current
    PaneTitle(
        "Home Assistant",
        if (touch) "Home Assistant can see what is playing on this phone. Paste the URL of an automation's Webhook trigger here."
        else "Home Assistant can see what is playing on this TV and turn on a channel. Paste the URL of an automation's Webhook trigger here, or send it from the phone setup page."
    )
    StatusChip(if (connected) "Telling Home Assistant what is playing" else "Not set up", ok = connected)
    Spacer(Modifier.height(12.dp))
    SettingsField("Webhook URL", drafts.ha, placeholder = "http://homeassistant.local:8123/api/webhook/...", display = ::displayHost) { drafts.ha = it }
    Spacer(Modifier.height(14.dp))
    ButtonRow {
        PillButton("Save", { save() }, icon = TvIcons.Check)
        PillButton(if (busy) "Sending" else "Send test", { sendTest() }, enabled = !busy)
    }
    Message(message)

    SectionLabel(if (touch) "This phone" else "This TV", Modifier.padding(top = 22.dp, bottom = 6.dp))
    Text(
        "Reports itself as \"$device\". The name comes from the ${if (touch) "phone" else "TV"}'s own settings, under About, Device name.",
        style = TvType.Small,
        color = Tv.Ink2,
        modifier = Modifier.widthIn(max = 560.dp)
    )

    SectionLabel("Channel links", Modifier.padding(top = 22.dp, bottom = 6.dp))
    Text(
        if (touch) "Opening one of these on this phone starts the app on that channel."
        else "Home Assistant opens these with the Android TV Remote integration. They start the app if it is closed.",
        style = TvType.Small,
        color = Tv.Ink2,
        modifier = Modifier.widthIn(max = 560.dp)
    )
    Spacer(Modifier.height(8.dp))
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LinkExample("cabletv://channel/12", "Channel number 12")
        LinkExample("cabletv://channel/ESPN", "The channel named ESPN")
        LinkExample("cabletv://live", "Live TV on the last channel")
    }
}

@Composable
private fun LinkExample(link: String, meaning: String) {
    if (LocalTouch.current) {
        Column(Modifier.padding(bottom = 4.dp)) {
            Text(link, style = TvType.SmallStrong.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace))
            Text(meaning, style = TvType.Small, color = Tv.Ink2)
        }
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            link,
            style = TvType.SmallStrong.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
            modifier = Modifier.width(250.dp),
            maxLines = 1
        )
        Text(meaning, style = TvType.Small, color = Tv.Ink2)
    }
}

private fun expiryLabel(ms: Long): String =
    java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy"))

@Composable
private fun UpdatesPane(
    update: AppUpdater.Release?,
    message: String?,
    checking: Boolean,
    installing: Boolean,
    onCheck: () -> Unit,
    onInstall: (AppUpdater.Release) -> Unit,
    lastCrash: String?,
    onClearCrash: () -> Unit
) {
    PaneTitle("Updates", "New versions come from your GitHub builds. Installing always asks you to confirm.")
    if (update != null) {
        StatusChip("Build ${update.versionCode} is ready. You have build ${BuildConfig.VERSION_CODE}.", ok = false)
    } else {
        StatusChip("You have build ${BuildConfig.VERSION_CODE}", ok = true)
    }
    Spacer(Modifier.height(14.dp))
    ButtonRow {
        if (update != null) {
            PillButton(
                if (installing) "Downloading" else "Install build ${update.versionCode}",
                { onInstall(update) },
                icon = TvIcons.Download,
                enabled = !installing
            )
        }
        PillButton(if (checking) "Checking" else "Check for updates", onCheck, enabled = !checking)
    }
    Message(message)
    if (lastCrash != null) {
        SectionLabel("Last problem", Modifier.padding(top = 22.dp, bottom = 6.dp))
        Text(
            "The app closed unexpectedly. If you report it, include a photo of this.",
            style = TvType.Small,
            color = Tv.Ink2
        )
        Spacer(Modifier.height(8.dp))
        Text(
            lastCrash.lines().filter { it.isNotBlank() }.take(14).joinToString("\n"),
            style = TvType.Caption.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
            color = Tv.Ink2,
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Tv.Surface).padding(12.dp)
        )
        Spacer(Modifier.height(10.dp))
        PillButton("Clear", onClearCrash)
    }
}

private fun channelCount(n: Int) = if (n == 1) "1 channel" else "$n channels"

/** A button that asks for a second press before doing something hard to undo. */
@Composable
private fun ConfirmButton(label: String, confirmLabel: String, onConfirm: () -> Unit) {
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(armed) {
        if (armed) {
            delay(4000)
            armed = false
        }
    }
    PillButton(if (armed) confirmLabel else label, {
        if (armed) {
            armed = false
            onConfirm()
        } else {
            armed = true
        }
    }, onFocus = { if (!it) armed = false })
}

/** A labelled on and off switch. The whole row is one target, so OK flips it. */
@Composable
fun SwitchRow(label: String, sub: String?, checked: Boolean, onToggle: () -> Unit) {
    Focusable(onClick = onToggle, modifier = Modifier.fillMaxWidth().heightIn(min = tapHeight(44.dp)), shape = RoundedCornerShape(10.dp), color = Tv.Surface, contentAlignment = Alignment.CenterStart) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (LocalTouch.current) {
                // A phone is too narrow for both on one line.
                Column(Modifier.weight(1f)) {
                    Text(label, style = TvType.BodyStrong, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (sub != null) Text(sub, style = TvType.Small, color = ink3, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            } else {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, style = TvType.BodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (sub != null) Text("  ·  $sub", style = TvType.Small, color = ink3, maxLines = 1)
                }
            }
            Spacer(Modifier.width(12.dp))
            val focused = LocalFocused.current
            Box(
                Modifier
                    .size(38.dp, 22.dp)
                    .clip(CircleShape)
                    .background(if (checked) Tv.Ok else if (focused) Color(0xFFC9CED6) else Tv.Surface3)
                    .padding(3.dp),
                contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
            ) {
                Box(Modifier.size(16.dp).clip(CircleShape).background(if (checked) Color.White else Tv.Ink2))
            }
        }
    }
}

/**
 * A text setting. Moving over it only highlights it, so the keyboard stays closed. OK starts
 * editing and opens the keyboard. Done or Back finishes and returns the highlight to the row.
 */
@Composable
fun SettingsField(
    label: String,
    value: String,
    secret: Boolean = false,
    placeholder: String = "",
    /** How the row shows the value when it is not being edited. Editing always shows the full value. */
    display: ((String) -> String)? = null,
    onEditingFinished: (() -> Unit)? = null,
    /** The keyboard a phone opens. A TV always uses the one for addresses. */
    keyboard: KeyboardType = KeyboardType.Uri,
    onChange: (String) -> Unit
) {
    if (LocalTouch.current) {
        TouchField(label, value, secret, placeholder, display, onEditingFinished, keyboard, onChange)
        return
    }
    var editing by remember { mutableStateOf(false) }
    val row = remember { FocusRequester() }
    val input = remember { FocusRequester() }
    val scope = rememberCoroutineScope()

    fun finish() {
        onEditingFinished?.invoke()
        editing = false
        scope.launch {
            withFrameNanos { }
            runCatching { row.requestFocus() }
        }
    }

    BackHandler(enabled = editing) { finish() }
    LaunchedEffect(editing) {
        if (editing) {
            withFrameNanos { }
            runCatching { input.requestFocus() }
        }
    }

    Focusable(
        onClick = { editing = true },
        modifier = Modifier.fillMaxWidth().heightIn(min = tapHeight(44.dp)).focusRequester(row),
        shape = RoundedCornerShape(10.dp),
        color = if (editing) Tv.Surface3 else Tv.Surface,
        contentAlignment = Alignment.CenterStart
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = TvType.Small, color = ink2, modifier = Modifier.width(150.dp), maxLines = 1)
            if (editing) {
                BasicTextField(
                    value = value,
                    onValueChange = onChange,
                    singleLine = true,
                    textStyle = TvType.BodyStrong.copy(color = Tv.Ink),
                    cursorBrush = SolidColor(Tv.Accent),
                    visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (secret) KeyboardType.Password else KeyboardType.Uri,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { finish() }),
                    modifier = Modifier.weight(1f).focusRequester(input)
                )
            } else {
                Text(
                    when {
                        value.isEmpty() -> placeholder.ifEmpty { "Not set" }
                        secret -> "•".repeat(value.length.coerceAtMost(16))
                        display != null -> display(value)
                        else -> value
                    },
                    style = if (value.isEmpty()) TvType.Small else TvType.BodyStrong,
                    color = if (value.isEmpty()) ink3 else androidx.compose.material3.LocalContentColor.current,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(10.dp))
                Text("Edit", style = TvType.Caption, color = ink3)
            }
        }
    }
}

/**
 * [SettingsField] for a phone: the label sits above the value, so a narrow screen keeps its width for
 * what is typed. A tap opens the keyboard. Done, Back or tapping another field finishes.
 */
@Composable
private fun TouchField(
    label: String,
    value: String,
    secret: Boolean,
    placeholder: String,
    display: ((String) -> String)?,
    onEditingFinished: (() -> Unit)?,
    keyboard: KeyboardType,
    onChange: (String) -> Unit
) {
    var editing by remember { mutableStateOf(false) }
    var field by remember { mutableStateOf(TextFieldValue(value)) }
    val finished by rememberUpdatedState(onEditingFinished)

    fun finish() {
        if (!editing) return
        editing = false
        finished?.invoke()
    }

    BackHandler(enabled = editing) { finish() }
    Focusable(
        onClick = {
            if (!editing) {
                field = TextFieldValue(value, TextRange(value.length))
                editing = true
            }
        },
        modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
        shape = RoundedCornerShape(10.dp),
        color = if (editing) Tv.Surface3 else Tv.Surface,
        contentAlignment = Alignment.CenterStart
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(label, style = TvType.Caption, color = if (editing) Tv.Accent else Tv.Ink2)
                Spacer(Modifier.height(2.dp))
                if (editing) {
                    val input = remember { FocusRequester() }
                    // Losing focus also happens once before the field first gets it, which does not count.
                    var hadFocus by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) { runCatching { input.requestFocus() } }
                    BasicTextField(
                        value = field,
                        onValueChange = { new ->
                            val changed = new.text != field.text
                            field = new
                            if (changed) onChange(new.text)
                        },
                        singleLine = true,
                        textStyle = TvType.Section.copy(color = Tv.Ink),
                        cursorBrush = SolidColor(Tv.Accent),
                        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                        keyboardOptions = KeyboardOptions(
                            autoCorrectEnabled = false,
                            keyboardType = if (secret) KeyboardType.Password else keyboard,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = { finish() }),
                        modifier = Modifier.fillMaxWidth().focusRequester(input).onFocusChanged {
                            if (it.isFocused) hadFocus = true else if (hadFocus) finish()
                        }
                    )
                } else {
                    Text(
                        when {
                            value.isEmpty() -> placeholder.ifEmpty { "Not set" }
                            secret -> "•".repeat(value.length.coerceAtMost(16))
                            display != null -> display(value)
                            else -> value
                        },
                        style = if (value.isEmpty()) TvType.Body else TvType.Section,
                        color = if (value.isEmpty()) Tv.Ink3 else Tv.Ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (!editing) {
                Spacer(Modifier.width(10.dp))
                Text("Edit", style = TvType.Caption, color = Tv.Ink3)
            }
        }
    }
}
