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
internal fun RecordingsPane(fallbackFocus: FocusRequester) {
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
        SettingsNote("A reminder only appears while the app is open. Waking the device keeps the box from sleeping while the reminder is on screen.")
        IntSetting("Remind before", player.options.remindLeadMin, "Minutes", 1..120) { n ->
            player.update { it.copy(remindLeadMin = n) }
        }
        IntSetting("Reminder stays", player.options.reminderPopupSec, "Seconds", 5..120) { n ->
            player.update { it.copy(reminderPopupSec = n) }
        }
        ToggleNote("Keep the box awake", "Stops the device sleeping while a reminder is on screen.", player.options.reminderWakesDevice) {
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
