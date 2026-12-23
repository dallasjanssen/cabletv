package com.dallas.cabletv.ui

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * A four-digit PIN pad for the parental lock. It works with the on-screen keys, which suit a
 * remote, and with the number keys. [onComplete] gets the PIN once four digits are entered.
 */
@Composable
fun PinPad(
    title: String,
    subtitle: String,
    onComplete: (String) -> Unit,
    onCancel: () -> Unit
) {
    var digits by remember { mutableStateOf("") }
    val firstKey = remember { FocusRequester() }

    BackHandler { onCancel() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { firstKey.requestFocus() }
    }

    fun press(key: String) {
        when (key) {
            "cancel" -> onCancel()
            "del" -> digits = digits.dropLast(1)
            else -> if (digits.length < 4) {
                digits += key
                if (digits.length == 4) {
                    val entered = digits
                    digits = ""
                    onComplete(entered)
                }
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(if (LocalTouch.current) Tv.Scrim else Color(0xD1050608))
            // On a phone, taps beside the keys must not reach the screen behind the pad.
            .then(if (LocalTouch.current) Modifier.pointerInput(Unit) { detectTapGestures { } } else Modifier)
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (val code = ev.nativeKeyEvent.keyCode) {
                    in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> {
                        press((code - KeyEvent.KEYCODE_0).toString())
                        true
                    }
                    // The number pad on a keyboard, or on remotes that send those codes.
                    in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> {
                        press((code - KeyEvent.KEYCODE_NUMPAD_0).toString())
                        true
                    }
                    KeyEvent.KEYCODE_DEL -> {
                        press("del")
                        true
                    }
                    else -> false
                }
            },
        contentAlignment = Alignment.Center
    ) {
        if (LocalTouch.current) {
            TouchPinPad(title, subtitle, digits.length) { press(it) }
            return@Box
        }
        Column(Modifier.trapFocus().width(340.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, style = TvType.Headline, textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text(subtitle, style = TvType.Small, color = Tv.Ink2, textAlign = TextAlign.Center)
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                repeat(4) { i ->
                    val on = i < digits.length
                    Box(
                        Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(if (on) Tv.Accent else Color.Transparent)
                            .border(2.dp, if (on) Tv.Accent else Tv.Ink3, CircleShape)
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
            val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("cancel", "0", "del"))
            rows.forEachIndexed { r, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEachIndexed { c, key ->
                        Focusable(
                            onClick = { press(key) },
                            modifier = Modifier
                                .size(64.dp, 44.dp)
                                .then(if (r == 0 && c == 0) Modifier.focusRequester(firstKey) else Modifier),
                            shape = RoundedCornerShape(10.dp),
                            color = Tv.Surface2,
                            focusScale = 1.06f,
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                when (key) {
                                    "cancel" -> "Cancel"
                                    "del" -> "Delete"
                                    else -> key
                                },
                                style = if (key.length > 1) TvType.CaptionStrong else TvType.Section
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }
}

/** The pad for fingers: larger keys, with the title above them, or beside them when the phone is sideways. */
@Composable
private fun TouchPinPad(title: String, subtitle: String, entered: Int, onKey: (String) -> Unit) {
    val heading: @Composable () -> Unit = {
        Column(Modifier.widthIn(max = 300.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, style = TvType.Headline, textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text(subtitle, style = TvType.Body, color = Tv.Ink2, textAlign = TextAlign.Center)
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                repeat(4) { i ->
                    val on = i < entered
                    Box(
                        Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(if (on) Tv.Accent else Color.Transparent)
                            .border(2.dp, if (on) Tv.Accent else Tv.Ink3, CircleShape)
                    )
                }
            }
        }
    }
    val keys: @Composable (Boolean) -> Unit = { short ->
        val gap = if (short) 8.dp else 12.dp
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("cancel", "0", "del")).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEach { key ->
                        Focusable(
                            onClick = { onKey(key) },
                            modifier = Modifier.size(84.dp, if (short) 56.dp else 64.dp),
                            shape = RoundedCornerShape(14.dp),
                            color = if (key.length > 1) Color.Transparent else Tv.Surface2,
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                when (key) {
                                    "cancel" -> "Cancel"
                                    "del" -> "Delete"
                                    else -> key
                                },
                                style = if (key.length > 1) TvType.BodyStrong else TvType.Headline
                            )
                        }
                    }
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Sideways there is no height for the title and four rows of keys.
        val short = maxHeight < 480.dp
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(16.dp), contentAlignment = Alignment.Center) {
            if (short) {
                Row(horizontalArrangement = Arrangement.spacedBy(48.dp), verticalAlignment = Alignment.CenterVertically) {
                    heading()
                    keys(true)
                }
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(32.dp)) {
                    heading()
                    keys(false)
                }
            }
        }
    }
}
