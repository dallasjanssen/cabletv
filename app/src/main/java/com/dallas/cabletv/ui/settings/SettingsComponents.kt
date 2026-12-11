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
internal fun PaneTitle(title: String, lead: String) {
    Text(title, style = TvType.Headline)
    Spacer(Modifier.height(4.dp))
    Text(lead, style = TvType.Small, color = Tv.Ink2, modifier = Modifier.widthIn(max = 560.dp))
    Spacer(Modifier.height(14.dp))
}

@Composable
internal fun Message(text: String?) {
    if (text == null) return
    // Messages can quote an address from an error, so logins are hidden here as well.
    Text(CrashLog.redact(text), style = TvType.SmallStrong, color = Tv.Ink2, modifier = Modifier.padding(top = 10.dp).widthIn(max = 560.dp))
}

internal fun channelCount(n: Int) = if (n == 1) "1 channel" else "$n channels"

/** A button that asks for a second press before doing something hard to undo. */
@Composable
internal fun ConfirmButton(label: String, confirmLabel: String, onConfirm: () -> Unit) {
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
    Focusable(onClick = onToggle, modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp), shape = RoundedCornerShape(10.dp), color = Tv.Surface, contentAlignment = Alignment.CenterStart) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = TvType.BodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (sub != null) Text("  ·  $sub", style = TvType.Small, color = ink3, maxLines = 1)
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
    onChange: (String) -> Unit
) {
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
        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).focusRequester(row),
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
