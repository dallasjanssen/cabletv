package com.dallas.cabletv.ui

import android.app.Activity
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dallas.cabletv.BuildConfig
import com.dallas.cabletv.data.AppUpdater
import com.dallas.cabletv.data.HomeAssistantReporter
import com.dallas.cabletv.data.displayHost
import com.dallas.cabletv.data.maskUrlForDisplay
import com.dallas.cabletv.data.CrashLog
import com.dallas.cabletv.data.maskedLogin
import com.dallas.cabletv.data.friendlyError
import com.dallas.cabletv.data.isWebhookUrl
import com.dallas.cabletv.data.normalizeWebhookUrl
import com.dallas.cabletv.data.tvDeviceName
import com.dallas.cabletv.data.JellyfinClient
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

/** The five groups on the left of Settings. Each holds one or more sections, shown as tabs above the page. */
enum class SettingsGroup(val label: String, val icon: ImageVector) {
    Sources("Sources", TvIcons.Tv),
    Channels("Channels", TvIcons.Eye),
    Playback("Playback", TvIcons.Film),
    Household("Household", TvIcons.People),
    System("System", TvIcons.Download)
}

/**
 * The sections of Settings. Each belongs to one [SettingsGroup]. The order here is the order of the
 * tabs inside a group. App.kt opens Settings on one of these, and the group follows from it.
 */
enum class SettingsPane(val label: String, val icon: ImageVector, val group: SettingsGroup) {
    Live("Live TV", TvIcons.Tv, SettingsGroup.Sources),
    Library("Movies & Shows", TvIcons.Film, SettingsGroup.Sources),
    Channels("Channel list", TvIcons.Eye, SettingsGroup.Channels),
    Picture("Picture & sound", TvIcons.Tv, SettingsGroup.Playback),
    Recordings("Recordings", TvIcons.Download, SettingsGroup.Playback),
    Profiles("Profiles", TvIcons.People, SettingsGroup.Household),
    Lock("Parental lock", TvIcons.Lock, SettingsGroup.Household),
    Phone("Set up with your phone", TvIcons.Phone, SettingsGroup.Household),
    Updates("Updates", TvIcons.Download, SettingsGroup.System),
    Backup("Backup & restore", TvIcons.Download, SettingsGroup.System),
    HomeAssistant("Home Assistant", TvIcons.Home, SettingsGroup.System);

    companion object {
        /** The sections of [group], in tab order. */
        fun of(group: SettingsGroup): List<SettingsPane> = entries.filter { it.group == group }
    }
}

internal fun phoneBool(value: String?): Boolean =
    value == "1" || value.equals("true", ignoreCase = true) || value.equals("on", ignoreCase = true)

/** What the person has typed but not saved yet. Phone setup fills these in too. */
internal class Drafts(s: Settings) {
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
    var pane by rememberSaveable { mutableStateOf(startPane) }
    var narrowOpen by rememberSaveable { mutableStateOf(false) }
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

    val groupRequesters = remember { SettingsGroup.entries.associateWith { FocusRequester() } }
    val sectionRequesters = remember { SettingsPane.entries.associateWith { FocusRequester() } }
    val focusManager = LocalFocusManager.current
    val group = pane.group
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { groupRequesters.getValue(pane.group).requestFocus() }
    }
    // Coming back to the group list on a narrow screen puts the highlight on the group just left.
    LaunchedEffect(narrowOpen) {
        if (!narrowOpen) {
            withFrameNanos { }
            runCatching { groupRequesters.getValue(pane.group).requestFocus() }
        }
    }
    // Back from inside a group returns to the group list. Back again leaves for the tab bar.
    var insideGroup by remember { mutableStateOf(false) }

    // These panes can list thousands of groups, so they scroll as lazy lists of their own.
    val lazyPane = pane == SettingsPane.Channels || pane == SettingsPane.Lock
    // Back leaves one channel's settings before it leaves the page.
    var arrangingChannel by remember { mutableStateOf(false) }
    LaunchedEffect(pane) {
        if (pane != SettingsPane.Channels) arrangingChannel = false
    }

    TabScaffold(Tab.Settings, nav, modifier = Modifier.background(Tv.Bg), backEnabled = !narrowOpen && !arrangingChannel) { narrow ->
        val side = gutter(narrow)
        BackHandler(enabled = narrow && narrowOpen) { narrowOpen = false }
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
                SettingsPane.Recordings -> RecordingsPane(groupRequesters.getValue(SettingsGroup.Playback))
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

        BackHandler(enabled = !narrow && insideGroup && !arrangingChannel) {
            runCatching { groupRequesters.getValue(pane.group).requestFocus() }
        }

        if (narrow) {
            if (!narrowOpen) {
                Column(Modifier.fillMaxSize().padding(top = 60.dp).padding(horizontal = side).verticalScroll(rememberScrollState())) {
                    SettingsGroup.entries.forEach { g ->
                        PaneListItem(g.label, g.icon, selected = false, Modifier.focusRequester(groupRequesters.getValue(g)).testTag("settings-group-${g.name}")) {
                            pane = SettingsPane.of(g).first()
                            narrowOpen = true
                        }
                    }
                }
            } else {
                Column(Modifier.fillMaxSize().padding(top = 60.dp).padding(horizontal = side)) {
                    SectionTabs(group, pane, sectionRequesters, onSelect = { pane = it }, onEnter = { focusManager.moveFocus(FocusDirection.Down) })
                    key(pane) {
                        Column(
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .then(if (lazyPane) Modifier else Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp))
                        ) {
                            paneContent()
                        }
                    }
                }
            }
        } else {
            Row(Modifier.fillMaxSize().padding(top = 62.dp)) {
                Column(
                    Modifier
                        .padding(start = side - 12.dp)
                        .width(262.dp)
                        .focusProperties { enter = { groupRequesters.getValue(pane.group) } }
                        .focusGroup(),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    SettingsGroup.entries.forEach { g ->
                        PaneListItem(
                            g.label,
                            g.icon,
                            selected = g == group,
                            modifier = Modifier
                                .focusRequester(groupRequesters.getValue(g))
                                .testTag("settings-group-${g.name}")
                                .focusProperties {
                                    // A group with tabs is entered on its tab, not on whatever sits level with the group.
                                    if (SettingsPane.of(g).size > 1) {
                                        right = sectionRequesters.getValue(if (pane.group == g) pane else SettingsPane.of(g).first())
                                    }
                                },
                            onFocus = { if (pane.group != g) pane = SettingsPane.of(g).first() }
                        ) {
                            // OK on a group moves into it.
                            focusManager.moveFocus(FocusDirection.Right)
                        }
                    }
                }
                Spacer(Modifier.width(22.dp))
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .onFocusChanged { insideGroup = it.hasFocus }
                        .focusProperties {
                            exit = { dir -> if (dir == FocusDirection.Left) groupRequesters.getValue(pane.group) else FocusRequester.Default }
                        }
                        .focusGroup()
                        .padding(end = side)
                ) {
                    SectionTabs(group, pane, sectionRequesters, onSelect = { pane = it }, onEnter = { focusManager.moveFocus(FocusDirection.Down) })
                    key(pane) {
                        Column(
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .then(if (lazyPane) Modifier else Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp))
                        ) {
                            paneContent()
                        }
                    }
                }
            }
        }
    }
}

/**
 * The sections of one group as a row of tabs above the page. A group with a single section shows
 * no tabs. Moving onto a tab shows its section, and OK moves down into the page.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun SectionTabs(
    group: SettingsGroup,
    current: SettingsPane,
    requesters: Map<SettingsPane, FocusRequester>,
    onSelect: (SettingsPane) -> Unit,
    onEnter: () -> Unit
) {
    val sections = SettingsPane.of(group)
    if (sections.size < 2) return
    Row(
        Modifier
            .padding(bottom = 14.dp)
            .horizontalScroll(rememberScrollState())
            .focusProperties { enter = { requesters.getValue(current) } }
            .focusGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        sections.forEach { p ->
            Focusable(
                onClick = onEnter,
                modifier = Modifier.height(38.dp).focusRequester(requesters.getValue(p)).testTag("settings-tab-${p.name}"),
                shape = RoundedCornerShape(19.dp),
                color = if (p == current) Tv.Surface2 else Color.Transparent,
                onFocus = { if (it && p != current) onSelect(p) },
                contentAlignment = Alignment.Center
            ) {
                Text(p.label, style = TvType.SmallStrong, maxLines = 1, modifier = Modifier.padding(horizontal = 16.dp))
            }
        }
    }
}

@Composable
internal fun PaneListItem(label: String, icon: ImageVector, selected: Boolean, modifier: Modifier, onFocus: (() -> Unit)? = null, onClick: () -> Unit) {
    Focusable(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(42.dp),
        shape = RoundedCornerShape(10.dp),
        color = if (selected) Tv.Surface2 else Color.Transparent,
        onFocus = { if (it) onFocus?.invoke() },
        contentAlignment = Alignment.CenterStart
    ) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = if (LocalFocused.current) Tv.FocusInk else Tv.Ink2)
            Spacer(Modifier.width(12.dp))
            Text(label, style = TvType.BodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

