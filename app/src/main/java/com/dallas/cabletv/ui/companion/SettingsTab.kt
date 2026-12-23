package com.dallas.cabletv.ui.companion

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dallas.cabletv.data.companion.client.ChannelSettings
import com.dallas.cabletv.data.companion.client.LibrarySettings
import com.dallas.cabletv.data.companion.client.LineupSummary
import com.dallas.cabletv.data.companion.client.LiveSettings
import com.dallas.cabletv.data.companion.client.SettingsChanges
import com.dallas.cabletv.data.companion.client.TvCopy
import com.dallas.cabletv.data.companion.client.TvSettings
import com.dallas.cabletv.data.displayHost
import com.dallas.cabletv.data.maskedLogin
import com.dallas.cabletv.ui.StatusChip
import com.dallas.cabletv.ui.Tv
import com.dallas.cabletv.ui.TvIcons
import com.dallas.cabletv.ui.TvType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONObject

/** The pages under More, in the order they are listed. */
internal enum class SettingsPage(val title: String, val about: String) {
    LIVE("Live TV", "How the TV gets its channels and guide"),
    LIBRARY("Movies & Shows", "Jellyfin sign in"),
    CHANNELS("Channel list", "Hidden and locked channels"),
    LINEUP("Channel lineup", "Channel numbers and order"),
    HOME_ASSISTANT("Home Assistant", "Tell it what is playing"),
    COPY("Copy on this phone", "Keep this TV's setup, or put it back"),
    DEBUG("Debug log", "What the TV recorded, for finding a problem");

    /** True for the pages that show what `get_settings` answers. */
    val needsSettings: Boolean get() = this == LIVE || this == LIBRARY || this == CHANNELS || this == HOME_ASSISTANT
}

/** The ways a TV can get its channels. It can use more than one at once. */
internal enum class LiveSource { LOGIN, PLAYLIST, STALKER }

/** The ways that have something filled in, or a server login, the usual one, when none has. */
internal fun sourcesInUse(live: LiveSettings): Set<LiveSource> = buildSet {
    if (live.server.isNotBlank()) add(LiveSource.LOGIN)
    if (live.playlist.isNotBlank()) add(LiveSource.PLAYLIST)
    if (live.stalkerPortal.isNotBlank()) add(LiveSource.STALKER)
    if (isEmpty()) add(LiveSource.LOGIN)
}

/**
 * The More page: a list of the TV's settings, each opening a page of its own. The PIN is asked for when
 * a page needs it, not for looking at the list. Typing that is not saved stays until the TV's screen closes.
 */
@Composable
internal fun SettingsTab(m: TvScreenModel, reach: Reach, page: SettingsPage?, onOpen: (SettingsPage) -> Unit) {
    val load by m.settings.collectAsState()
    val sections by m.sections.collectAsState()
    val online = reach == Reach.ONLINE

    if (page == null) {
        val settings = (load as? SettingsLoad.Loaded)?.settings
        SettingsList(settings, onOpen)
        return
    }
    LaunchedEffect(online, load, page) {
        if (online && page.needsSettings && load is SettingsLoad.Idle) m.loadSettings()
    }
    LaunchedEffect(online, page) {
        if (online && page == SettingsPage.LINEUP) m.loadLineup()
        if (page == SettingsPage.COPY) m.loadCopy()
    }

    Column(Modifier.fillMaxSize()) {
        key(page) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                val loaded = load as? SettingsLoad.Loaded
                when {
                    page == SettingsPage.COPY -> CopySection(m, online, sections)
                    page == SettingsPage.DEBUG -> if (online) DebugPage(m) else NeedsOpenTv(page.title, reach)
                    page == SettingsPage.LINEUP -> if (online) LineupSection(m, sections) else NeedsOpenTv(page.title, reach)
                    loaded != null -> SettingsForm(page, loaded.settings, m.drafts, sections) { key, change -> m.save(key, change) }
                    !online -> NeedsOpenTv(page.title, reach)
                    load is SettingsLoad.Failed -> SectionCard(null) {
                        MessageLine((load as SettingsLoad.Failed).message, error = true)
                        SecondaryButton("Try again", onClick = { m.loadSettings() }, modifier = Modifier.fillMaxWidth())
                    }
                    else -> Text("Loading...", style = TvType.Body, color = Tv.Ink3)
                }
            }
        }
    }
}

@Composable
private fun NeedsOpenTv(what: String, reach: Reach) {
    SectionCard(null) {
        Text(if (reach == Reach.CONNECTING) "Connecting to the TV..." else "$what needs Cable TV open on the TV.", style = TvType.Body, color = Tv.Ink2)
    }
}

/** The form for one of the pages that `get_settings` answers. */
@Composable
internal fun SettingsForm(
    page: SettingsPage,
    s: TvSettings,
    drafts: SettingsDrafts,
    sections: Map<String, SectionResult>,
    onSave: (section: String, change: JSONObject) -> Unit
) {
    when (page) {
        SettingsPage.LIVE -> LiveSection(s.live, drafts, sections["live"]) { onSave("live", it) }
        SettingsPage.LIBRARY -> LibrarySection(s.library, drafts, sections["library"]) { onSave("library", it) }
        SettingsPage.CHANNELS -> ChannelsSection(s.channels, s.activeProfileName, drafts, sections["channels"]) { onSave("channels", it) }
        SettingsPage.HOME_ASSISTANT -> WebhookSection(s.webhook, drafts, sections["home_assistant"]) { onSave("home_assistant", it) }
        else -> Unit
    }
}

/** The list of pages. [settings] adds how things stand once they have been read. */
@Composable
internal fun SettingsList(settings: TvSettings?, onOpen: (SettingsPage) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        for (page in SettingsPage.entries) {
            val state = when {
                settings == null -> null
                page == SettingsPage.LIVE -> liveStatus(settings.live)
                page == SettingsPage.LIBRARY -> if (settings.library.signedIn) "Signed in" else "Not signed in"
                page == SettingsPage.HOME_ASSISTANT -> if (settings.webhook.isBlank()) "Off" else "On"
                else -> null
            }
            ListRow(
                title = page.title,
                onClick = { onOpen(page) },
                detail = state ?: page.about,
                end = { Icon(TvIcons.ChevronRight, contentDescription = null, tint = Tv.Ink3, modifier = Modifier.size(20.dp)) }
            )
        }
    }
}

private fun liveStatus(live: LiveSettings): String = if (live.connected) "Connected, ${live.channelCount} channels" else "Not set up"

/** A part of a page that opens and closes from its title. */
@Composable
private fun FoldCard(title: String, note: String, open: Boolean, onToggle: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Tv.Surface)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = if (open) "close" else "open", onClick = onToggle)
                .heightIn(min = 56.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = TvType.Section, color = Tv.Ink)
                if (note.isNotEmpty()) Text(note, style = TvType.Small, color = Tv.Ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(TvIcons.ChevronDown, contentDescription = null, tint = Tv.Ink2, modifier = Modifier.size(22.dp).rotate(if (open) 180f else 0f))
        }
        if (open) {
            Column(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content
            )
        }
    }
}

@Composable
private fun SaveResult(result: SectionResult?) {
    if (result == null) return
    result.messages.forEach { MessageLine(it, error = false) }
    result.error?.let { MessageLine(it, error = true) }
}

@Composable
private fun LiveSection(live: LiveSettings, drafts: SettingsDrafts, result: SectionResult?, onSave: (JSONObject) -> Unit) {
    val used = remember { sourcesInUse(live) }
    // The ways in use start open. Tapping a title opens or closes it, whatever it was.
    var flipped by rememberSaveable { mutableStateOf(listOf<String>()) }

    @Composable
    fun Source(source: LiveSource, title: String, about: String, saved: String, content: @Composable ColumnScope.() -> Unit) {
        FoldCard(
            title,
            if (saved.isBlank()) about else displayHost(saved),
            open = (source in used) != (source.name in flipped),
            onToggle = { flipped = if (source.name in flipped) flipped - source.name else flipped + source.name },
            content = content
        )
    }

    @Composable
    fun Field(label: String, name: String, saved: String, secret: Boolean = false, address: Boolean = false, display: ((String) -> String)? = null) =
        LabeledField(
            label,
            drafts.text("live.$name", saved),
            { drafts.type("live.$name", it) },
            secret = secret,
            keyboardType = if (address) KeyboardType.Uri else KeyboardType.Text,
            display = if (address) ::displayHost else display
        )

    StatusChip(liveStatus(live), live.connected)
    Text("Use one of these. The TV can also use more than one at once.", style = TvType.Body, color = Tv.Ink2)
    Source(LiveSource.LOGIN, "Server login", "A server, username and password", live.server) {
        Field("Server", "server", live.server, address = true)
        Field("Username", "username", live.username, display = ::maskedLogin)
        Field("Password", "password", live.password, secret = true)
    }
    Source(LiveSource.PLAYLIST, "Playlist", "An M3U address", live.playlist) {
        Field("Playlist address (M3U)", "playlist", live.playlist, address = true)
    }
    Source(LiveSource.STALKER, "Stalker portal", "A portal and a MAC address", live.stalkerPortal) {
        Field("Portal address", "portal", live.stalkerPortal, address = true)
        Field("MAC address", "mac", live.stalkerMac)
    }
    SectionCard("Guide") {
        Text("Only needed when your provider gives a separate guide address.", style = TvType.Small, color = Tv.Ink2)
        Field("Guide address (XMLTV)", "guide", live.guide, address = true)
    }
    PrimaryButton(
        if (result?.busy == true) "Checking..." else "Check and save",
        onClick = {
            onSave(
                SettingsChanges.live(
                    drafts.text("live.server", live.server),
                    drafts.text("live.username", live.username),
                    drafts.text("live.password", live.password),
                    drafts.text("live.playlist", live.playlist),
                    drafts.text("live.guide", live.guide),
                    drafts.text("live.portal", live.stalkerPortal),
                    drafts.text("live.mac", live.stalkerMac)
                )
            )
        },
        modifier = Modifier.fillMaxWidth(),
        enabled = result?.busy != true
    )
    SaveResult(result)
}

@Composable
private fun LibrarySection(library: LibrarySettings, drafts: SettingsDrafts, result: SectionResult?, onSave: (JSONObject) -> Unit) {
    val server = drafts.text("library.server", library.server)
    val user = drafts.text("library.username")
    val pass = drafts.text("library.password")
    StatusChip(if (library.signedIn) "Signed in" else "Not signed in", library.signedIn)
    SectionCard(null) {
        if (library.signedIn) {
            if (library.server.isNotBlank()) Text(displayHost(library.server), style = TvType.Body, color = Tv.Ink2)
            SecondaryButton(
                if (result?.busy == true) "Signing out..." else "Sign out",
                onClick = { onSave(SettingsChanges.librarySignOut()) },
                modifier = Modifier.fillMaxWidth(),
                enabled = result?.busy != true
            )
        } else {
            LabeledField("Jellyfin server", server, { drafts.type("library.server", it) }, keyboardType = KeyboardType.Uri, display = ::displayHost)
            LabeledField("Username", user, { drafts.type("library.username", it) }, display = ::maskedLogin)
            LabeledField("Password", pass, { drafts.type("library.password", it) }, secret = true)
            PrimaryButton(
                if (result?.busy == true) "Signing in..." else "Sign in",
                onClick = { onSave(SettingsChanges.librarySignIn(server, user, pass)) },
                modifier = Modifier.fillMaxWidth(),
                enabled = result?.busy != true
            )
        }
        SaveResult(result)
    }
}

@Composable
private fun ChannelsSection(
    channels: ChannelSettings,
    profile: String?,
    drafts: SettingsDrafts,
    result: SectionResult?,
    onSave: (JSONObject) -> Unit
) {
    val hidden = drafts.text("channels.hidden", channels.hidden)
    val locked = drafts.text("channels.locked", channels.locked)
    SectionCard(null) {
        LabeledField(
            if (profile != null) "Hidden channels for $profile" else "Hidden channels",
            hidden, { drafts.type("channels.hidden", it) }, singleLine = false, minLines = 3
        )
        LabeledField("Locked channels", locked, { drafts.type("channels.locked", it) }, singleLine = false, minLines = 3)
        PrimaryButton(
            if (result?.busy == true) "Saving..." else "Save",
            onClick = { onSave(SettingsChanges.channels(hidden, locked, channels.stripPrefixes)) },
            modifier = Modifier.fillMaxWidth(),
            enabled = result?.busy != true
        )
        SaveResult(result)
    }
}

@Composable
private fun WebhookSection(webhook: String, drafts: SettingsDrafts, result: SectionResult?, onSave: (JSONObject) -> Unit) {
    val url = drafts.text("home_assistant.webhook", webhook)
    SectionCard(null) {
        Text("The TV sends what is playing to this webhook address. Leave it empty to turn that off.", style = TvType.Body, color = Tv.Ink2)
        LabeledField("Webhook address", url, { drafts.type("home_assistant.webhook", it) }, keyboardType = KeyboardType.Uri, display = ::displayHost)
        PrimaryButton(
            if (result?.busy == true) "Saving..." else "Save",
            onClick = { onSave(SettingsChanges.webhook(url)) },
            modifier = Modifier.fillMaxWidth(),
            enabled = result?.busy != true
        )
        SaveResult(result)
    }
}

/** The channel lineup: load it, add the OpenRouter key, then build. Every step runs on the TV. */
@Composable
private fun LineupSection(m: TvScreenModel, sections: Map<String, SectionResult>) {
    val load by m.lineup.collectAsState()
    val summary = load.summary
    val result = sections["lineup"]
    val busy = result?.busy == true
    val running = summary?.running == true
    val drafts = m.drafts
    val csv = drafts.text(SettingsDrafts.LINEUP_CSV)
    val key = drafts.text(SettingsDrafts.LINEUP_KEY)
    val model = drafts.text(SettingsDrafts.LINEUP_MODEL, summary?.model.orEmpty())
    var advanced by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(running) {
        if (running) m.pollWhileBuilding()
    }

    val ready = summary != null && summary.lineupChannels > 0 && summary.keySet && model.isNotBlank()

    SectionCard(null) {
        Text(lineupStatus(summary), style = TvType.Body, color = Tv.Ink2)
        summary?.build?.takeIf { it.state != "idle" }?.let { b ->
            val text = when {
                b.state == "running" && b.total > 0 -> "Building: ${b.done} of ${b.total} requests done."
                b.state == "running" -> "Starting the build..."
                else -> b.message
            }
            MessageLine(text, error = b.state == "failed")
        }
        load.error?.let { MessageLine(it, error = true) }

        PrimaryButton(
            if (busy) "Loading..." else "Use the DIRECTV lineup",
            onClick = { m.useBuiltInLineup() },
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy
        )
        Text("The DIRECTV streaming channel list from 11/1/2026.", style = TvType.Small, color = Tv.Ink3)
        LabeledField("Or paste your own lineup CSV", csv, { drafts.type(SettingsDrafts.LINEUP_CSV, it) }, singleLine = false, minLines = 3, maxLines = 8)
        SecondaryButton(
            "Save pasted lineup",
            onClick = { m.putLineupCsv(csv) },
            modifier = Modifier.fillMaxWidth(),
            enabled = csv.isNotBlank() && !busy
        )
        SaveResult(result)
    }

    FoldCard("Advanced", "Place the remaining channels with OpenRouter", advanced, onToggle = { advanced = !advanced }) {
        Text(
            "A build asks a model on OpenRouter to place the channels this lineup does not match by name. Each build uses OpenRouter credit.",
            style = TvType.Small,
            color = Tv.Ink2
        )
        LabeledField("OpenRouter key", key, { drafts.type(SettingsDrafts.LINEUP_KEY, it) }, secret = true)
        if (summary?.keySet == true) {
            Text("Leave the key empty to keep the one already saved.", style = TvType.Small, color = Tv.Ink3)
        }
        LabeledField("OpenRouter model", model, { drafts.type(SettingsDrafts.LINEUP_MODEL, it) })
        SecondaryButton(
            if (busy) "Saving..." else "Save key and model",
            onClick = { m.saveOpenRouter(key.trim().ifEmpty { null }, model.trim()) },
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy && model.isNotBlank()
        )
        PrimaryButton(
            if (running) "Building..." else "Build lineup",
            onClick = { m.buildLineup() },
            modifier = Modifier.fillMaxWidth(),
            enabled = ready && !running && !busy
        )
        SaveResult(result)
    }
}

private fun lineupStatus(summary: LineupSummary?): String = when {
    summary == null -> "Loading the lineup..."
    summary.lineupChannels == 0 -> "No lineup yet. Load the DIRECTV list below, or paste your own."
    else -> buildString {
        append("${summary.lineupChannels} lineup channels. ")
        append("${summary.placedByModel} placed by the model, ${summary.inGenreBlocks} in genre blocks")
        if (summary.overrides > 0) append(", ${summary.overrides} picked by hand")
        append(".")
        if (!summary.keySet) append(" Add an OpenRouter key under Advanced to place the rest.")
    }
}

/** A copy of the TV's setup, kept on this phone. Saving and restoring need the TV. */
@Composable
private fun CopySection(m: TvScreenModel, online: Boolean, sections: Map<String, SectionResult>) {
    val copy by m.copy.collectAsState()
    val result = sections["copy"]
    val busy = result?.busy == true
    var confirmRestore by remember { mutableStateOf(false) }
    SectionCard(null) {
        Text(copyStatus(copy), style = TvType.Body, color = Tv.Ink)
        Text(
            "A copy holds the TV's logins, PIN, channel settings, favorites and lineup. It is kept encrypted on this phone only.",
            style = TvType.Body,
            color = Tv.Ink2
        )
        PrimaryButton(
            if (busy) "Saving..." else "Save a copy from this TV",
            onClick = { confirmRestore = false; m.saveCopyToPhone() },
            modifier = Modifier.fillMaxWidth(),
            enabled = online && !busy
        )
        if (copy != null) {
            SecondaryButton(
                if (confirmRestore) "Tap again to replace the TV's setup" else "Restore copy to this TV",
                onClick = {
                    if (confirmRestore) {
                        confirmRestore = false
                        m.restoreCopyToTv()
                    } else {
                        confirmRestore = true
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = online && !busy
            )
            QuietButton(
                "Remove copy from this phone",
                onClick = { confirmRestore = false; m.deleteCopy() },
                enabled = !busy
            )
        }
        if (!online) Text("Connect to the TV to save or restore a copy.", style = TvType.Small, color = Tv.Ink3)
        SaveResult(result)
    }
}

private fun copyStatus(copy: TvCopy?): String {
    if (copy == null) return "No copy saved yet."
    val savedAt = SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault()).format(Date(copy.savedAtMs))
    val from = copy.tvName.ifBlank { "this TV" }
    return "Copy from $from, saved $savedAt."
}
