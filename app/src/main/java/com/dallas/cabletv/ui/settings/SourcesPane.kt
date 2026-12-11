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

/** Adds http:// to an address typed without a scheme, such as 192.168.1.5:8096. */
internal fun withHttpScheme(address: String): String {
    val t = address.trim()
    if (t.isEmpty() || Regex("^[A-Za-z][A-Za-z0-9+.-]*://").containsMatchIn(t)) return t
    return "http://$t"
}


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

@Composable
internal fun LivePane(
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
        SettingsField("Server", drafts.xs, placeholder = "http://example.com:8080", display = ::maskUrlForDisplay) { drafts.xs = it }
        SettingsField("Username", drafts.xu, display = ::maskedLogin) { drafts.xu = it }
        SettingsField("Password", drafts.xp, secret = true) { drafts.xp = it }
        SettingsField("Playlist link", drafts.m3u, placeholder = "Optional, kept alongside a login", display = ::maskUrlForDisplay) { drafts.m3u = it }
        SettingsField("Guide URL", drafts.epg, placeholder = "https://example.com/epg.xml", display = ::maskUrlForDisplay) { drafts.epg = it }
        SettingsField("Stalker portal", drafts.su, placeholder = "http://portal.example/stalker_portal", display = ::maskUrlForDisplay) { drafts.su = it }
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
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PillButton(if (busy) "Checking" else "Check and save", onSave, icon = TvIcons.Check, enabled = !busy)
        if (settings.hasLiveSource) ConfirmButton("Sign out", "Press again to sign out", onSignOut)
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
internal fun LibraryPane(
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
        SettingsField("Jellyfin server", drafts.js, placeholder = "http://192.168.1.20:8096", display = ::maskUrlForDisplay) { drafts.js = it }
        SettingsField("Username", drafts.ju, placeholder = if (signedIn) "Only to sign in again" else "", display = ::maskedLogin) { drafts.ju = it }
        SettingsField("Password", drafts.jp, secret = true, placeholder = "Used once, never stored") { drafts.jp = it }
    }
    Spacer(Modifier.height(14.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PillButton(if (busy) "Signing in" else "Sign in", onSave, icon = TvIcons.Check, enabled = !busy)
        if (signedIn) ConfirmButton("Sign out", "Press again to sign out", onSignOut)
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
    }
}

/** The Next Up windows the setting cycles through. Zero means no limit. */
internal val NEXT_UP_CHOICES = listOf(7, 30, 90, 0)

internal fun nextUpLabel(days: Int): String = when {
    days <= 0 -> "No limit"
    days == 1 -> "1 day"
    else -> "$days days"
}

internal fun expiryLabel(ms: Long): String =
    java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy"))
