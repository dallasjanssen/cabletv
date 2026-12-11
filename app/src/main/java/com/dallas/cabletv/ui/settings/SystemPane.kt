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
internal fun BackupPane(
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
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PillButton(if (busy) "Working" else "Backup now", onBackup, icon = TvIcons.Download, enabled = !busy)
        PillButton(if (busy) "Working" else "Restore backup", onRestore, icon = TvIcons.Check, enabled = !busy)
    }
    Spacer(Modifier.height(14.dp))
    SettingsNote("Paste a link that starts with http:// or https://. The backup is downloaded and restored here.")
    Spacer(Modifier.height(8.dp))
    SettingsField("Backup link", link, placeholder = "https://example.com/backup.json", display = ::maskUrlForDisplay) { link = it }
    Spacer(Modifier.height(10.dp))
    PillButton(if (busy) "Working" else "Restore from link", { onRestoreLink(link) }, icon = TvIcons.Download, enabled = !busy)
    Message(message)
}

/** http:// or https://, with the scheme in lower case. Anything else is refused. */
internal fun backupHttpUrl(url: String): String? = when {
    url.startsWith("https://", ignoreCase = true) -> "https://" + url.substring(8)
    url.startsWith("http://", ignoreCase = true) -> "http://" + url.substring(7)
    else -> null
}

internal fun downloadBackup(url: String): String {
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

/**
 * Where this TV tells Home Assistant what is playing, and the links Home Assistant can open.
 * The webhook URL is easier to paste from the phone setup page than to type with a remote.
 */
@Composable
internal fun HomeAssistantPane(settings: Settings, drafts: Drafts, onSave: (Settings) -> Unit) {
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

    PaneTitle(
        "Home Assistant",
        "Home Assistant can see what is playing on this TV and turn on a channel. Paste the URL of an automation's Webhook trigger here, or send it from the phone setup page."
    )
    StatusChip(if (connected) "Telling Home Assistant what is playing" else "Not set up", ok = connected)
    Spacer(Modifier.height(12.dp))
    SettingsField("Webhook URL", drafts.ha, placeholder = "http://homeassistant.local:8123/api/webhook/...", display = ::maskUrlForDisplay) { drafts.ha = it }
    Spacer(Modifier.height(14.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PillButton("Save", { save() }, icon = TvIcons.Check)
        PillButton(if (busy) "Sending" else "Send test", { sendTest() }, enabled = !busy)
    }
    Message(message)

    SectionLabel("This TV", Modifier.padding(top = 22.dp, bottom = 6.dp))
    Text(
        "Reports itself as \"$device\". The name comes from the TV's own settings, under About, Device name.",
        style = TvType.Small,
        color = Tv.Ink2,
        modifier = Modifier.widthIn(max = 560.dp)
    )

    SectionLabel("Channel links", Modifier.padding(top = 22.dp, bottom = 6.dp))
    Text(
        "Home Assistant opens these with the Android TV Remote integration. They start the app if it is closed.",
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
internal fun LinkExample(link: String, meaning: String) {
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

@Composable
internal fun UpdatesPane(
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
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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
            CrashLog.redact(lastCrash).lines().filter { it.isNotBlank() }.take(14).joinToString("\n"),
            style = TvType.Caption.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
            color = Tv.Ink2,
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Tv.Surface).padding(12.dp)
        )
        Spacer(Modifier.height(10.dp))
        PillButton("Clear", onClearCrash)
    }
}
