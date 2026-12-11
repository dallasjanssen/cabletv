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

@Composable
internal fun PhonePane(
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
internal fun PairedPhonesSection(phones: List<PairedPhone>, onRemove: (String) -> Unit) {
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
internal fun ProfilesPane(
    profiles: List<Profile>,
    activeId: String,
    onSwitch: (String) -> Unit,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
    showToast: (String) -> Unit
) {
    PaneTitle("Profiles", "Each person gets their own favorites, recently watched channels and resume points. Switch from the name at the top right.")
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
                        modifier = Modifier.weight(1f).height(46.dp).focusRequester(requester),
                        shape = RoundedCornerShape(10.dp),
                        color = Tv.Surface,
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Avatar(p.name, Modifier.size(26.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(p.name, style = TvType.BodyStrong, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (p.id == activeId) "Watching now" else "Switch to this profile", style = TvType.Caption, color = ink3)
                        }
                    }
                    if (p.id != ProfileStore.DEFAULT_ID) {
                        ConfirmButton("Remove", "Press again", {
                            focusAfterRemove = (profiles.getOrNull(i + 1) ?: profiles.getOrNull(i - 1))?.id
                            onRemove(p.id)
                        })
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(16.dp))
    SettingsField("New profile name", newName) { newName = it }
    Spacer(Modifier.height(10.dp))
    PillButton("Add profile", {
        onAdd(newName)
        showToast("Added ${newName.trim()}")
        newName = ""
    }, icon = TvIcons.Plus, enabled = newName.isNotBlank())
}

/** One switch in the Lock pane. [term] is what gets stored and matched. */
internal class LockGroup(val term: String, val label: String, val sub: String)

/**
 * Live groups and movie and show categories, one switch per name whatever its case, sorted.
 * A blank group is "Other", the way the lock matches it.
 */
internal fun lockGroups(channels: List<LiveChannel>, vodCategories: List<String>): List<LockGroup> {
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
internal fun LockPane(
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
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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
