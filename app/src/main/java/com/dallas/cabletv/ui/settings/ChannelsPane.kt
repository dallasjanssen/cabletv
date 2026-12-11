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
internal fun ChannelsPane(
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
                    SettingsField("Find a channel", query, placeholder = "Name, group, or number") { query = it }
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
                ToggleNote("Update the guide when the app opens", "Gets fresh listings each time you open the app.", player.options.epgUpdateOnStart) {
                    player.update { it.copy(epgUpdateOnStart = !it.epgUpdateOnStart) }
                }
                SectionLabel("On screen", Modifier.padding(top = 12.dp, bottom = 2.dp))
                ToggleNote("Open the last channel", "Live TV starts on the channel you watched last.", player.options.openLastChannel) {
                    player.update { it.copy(openLastChannel = !it.openLastChannel) }
                }
                ToggleNote("Show channel numbers", "Shows each channel's number in the guide and lists.", player.options.showChannelNumbers) {
                    player.update { it.copy(showChannelNumbers = !it.showChannelNumbers) }
                }
                ToggleNote("Show channel names", "Shows each channel's name in the guide and lists.", player.options.showChannelNames) {
                    player.update { it.copy(showChannelNames = !it.showChannelNames) }
                }
                ToggleNote("Show the catch-up mark", "Marks shows you can watch again from earlier.", player.options.showCatchupMark) {
                    player.update { it.copy(showCatchupMark = !it.showCatchupMark) }
                }
                ToggleNote("Two-line names", "Lets a long channel name wrap onto a second line.", player.options.twoLineNames) {
                    player.update { it.copy(twoLineNames = !it.twoLineNames) }
                }
                ToggleNote("Two-line programme titles", "Lets a long show title wrap onto a second line.", player.options.twoLineTitles) {
                    player.update { it.copy(twoLineTitles = !it.twoLineTitles) }
                }
                ToggleNote("Sort channels by how often they are watched", "Puts the channels you watch most near the top of the list.", player.options.sortByWatchTime) {
                    player.update { it.copy(sortByWatchTime = !it.sortByWatchTime) }
                }
            }
        }
        if (allChannels.isEmpty()) {
            item(key = "empty") { Message("Connect live TV to choose which groups show.") }
        } else {
            if (prefixes.isNotEmpty()) {
                item(key = "countries") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SectionLabel("Countries to show", Modifier.padding(top = 12.dp, bottom = 2.dp))
                        SettingsNote("Turn a country off to hide its channels from the list and the guide.")
                    }
                }
                items(prefixes, key = { "p:" + it.term }) { f ->
                    SwitchRow(f.label, channelCount(f.count), f.term !in hidden) { toggle(f.term) }
                }
            }
            if (categories.isNotEmpty()) {
                item(key = "groups") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SectionLabel("Groups to show", Modifier.padding(top = 12.dp, bottom = 2.dp))
                        SettingsNote("Turn a group off to hide it from the list and the guide.")
                    }
                }
                items(categories, key = { "g:" + it.term }) { f ->
                    SwitchRow(f.label, channelCount(f.count), f.term !in hidden) { toggle(f.term) }
                }
            }
        }
    }
}

@Composable
internal fun ChannelPickRow(channel: LiveChannel, hidden: Boolean, blocked: Boolean, onPick: () -> Unit) {
    val marks = listOfNotNull(if (hidden) "Hidden" else null, if (blocked) "Blocked" else null).joinToString(", ")
    Focusable(
        onClick = onPick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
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
