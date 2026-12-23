package com.dallas.cabletv.ui.companion

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dallas.cabletv.ui.Tv
import com.dallas.cabletv.ui.TvIcons
import com.dallas.cabletv.ui.TvType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A card with a title and a column of content, the building block of every phone screen. */
@Composable
fun SectionCard(
    title: String?,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Tv.Surface)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (title != null) Text(title, style = TvType.Section, color = Tv.Ink)
        content()
    }
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Tv.Accent,
            contentColor = Tv.FocusInk,
            disabledContainerColor = Tv.Surface3,
            disabledContentColor = Tv.Ink3
        )
    ) {
        Text(text, style = TvType.BodyStrong, maxLines = 1)
    }
}

@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Tv.Surface3,
            contentColor = Tv.Ink,
            disabledContainerColor = Tv.Surface2,
            disabledContentColor = Tv.Ink3
        )
    ) {
        Text(text, style = TvType.BodyStrong, maxLines = 1)
    }
}

/** A quiet text-only button for dialogs and small actions. */
@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    TextButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = ButtonDefaults.textButtonColors(contentColor = Tv.Accent, disabledContentColor = Tv.Ink3)
    ) {
        Text(text, style = TvType.BodyStrong)
    }
}

/** A text box in the app's colors. [secret] hides what is typed, with a Show button. */
@Composable
fun LabeledField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    secret: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    enabled: Boolean = true,
    placeholder: String? = null,
    imeAction: ImeAction = ImeAction.Default,
    onImeAction: (() -> Unit)? = null,
    /** Shown while the field is not focused, so a URL or login is not read out in full. Editing shows the real value. */
    display: ((String) -> String)? = null
) {
    var shown by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = if (display != null && !focused) display(value) else value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
        enabled = enabled,
        textStyle = TvType.Body,
        label = { Text(label) },
        placeholder = if (placeholder != null) {
            { Text(placeholder, color = Tv.Ink3) }
        } else {
            null
        },
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        visualTransformation = if (secret && !shown) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (secret) KeyboardType.Password else keyboardType,
            capitalization = KeyboardCapitalization.None,
            imeAction = imeAction
        ),
        keyboardActions = if (onImeAction != null) KeyboardActions { onImeAction() } else KeyboardActions.Default,
        trailingIcon = if (secret) {
            { QuietButton(if (shown) "Hide" else "Show", onClick = { shown = !shown }) }
        } else {
            null
        },
        shape = RoundedCornerShape(12.dp),
        colors = fieldColors()
    )
}

@Composable
internal fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Tv.Ink,
    unfocusedTextColor = Tv.Ink,
    disabledTextColor = Tv.Ink3,
    focusedBorderColor = Tv.Accent,
    unfocusedBorderColor = Tv.Surface3,
    disabledBorderColor = Tv.Surface2,
    focusedLabelColor = Tv.Accent,
    unfocusedLabelColor = Tv.Ink2,
    disabledLabelColor = Tv.Ink3,
    cursorColor = Tv.Accent,
    focusedContainerColor = Tv.Surface2,
    unfocusedContainerColor = Tv.Surface2,
    disabledContainerColor = Tv.Surface
)

/** A dot that is green when a TV is on the network and grey when it is not. */
@Composable
fun OnlineDot(online: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(10.dp)
            .clip(CircleShape)
            .background(if (online) Tv.Ok else Tv.Ink3)
            .semantics { contentDescription = if (online) "On the network" else "Not found" }
    )
}

/** A line of text under a form: calm grey for news, red for a problem. */
@Composable
fun MessageLine(text: String, error: Boolean, modifier: Modifier = Modifier) {
    Text(text, style = TvType.Small, color = if (error) Tv.Live else Tv.Ink2, modifier = modifier)
}

/** A light tap on the phone, for the remote's buttons. */
@Composable
fun rememberTap(): () -> Unit {
    val view = LocalView.current
    return remember(view) { { view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) } }
}

/**
 * A key on the remote: a rounded tile that taps lightly. Dimmed and inert when [enabled] is false. With
 * [repeats], the key goes out as soon as it is touched and again while it is held.
 */
@Composable
fun KeyTile(
    description: String,
    onPress: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = 52.dp,
    accent: Boolean = false,
    repeats: Boolean = false,
    content: @Composable () -> Unit
) {
    val tap = rememberTap()
    val press by rememberUpdatedState(onPress)
    val source = remember { MutableInteractionSource() }
    val scope = rememberCoroutineScope()
    val touch = when {
        !enabled -> Modifier
        !repeats -> Modifier.clickable(role = Role.Button) {
            tap()
            press()
        }
        else -> Modifier
            .indication(source, ripple())
            .semantics {
                role = Role.Button
                onClick { press(); true }
            }
            // Turning the key off or leaving the screen ends this, which stops a held key.
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = { at ->
                        val shown = PressInteraction.Press(at)
                        source.tryEmit(shown)
                        tap()
                        press()
                        val repeating = scope.launch {
                            var sent = 1
                            while (true) {
                                delay(pressDueMs(sent) - pressDueMs(sent - 1))
                                press()
                                sent++
                            }
                        }
                        try {
                            tryAwaitRelease()
                        } finally {
                            repeating.cancel()
                            source.tryEmit(PressInteraction.Release(shown))
                        }
                    }
                )
            }
    }
    Box(
        modifier
            .height(height)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(RoundedCornerShape(14.dp))
            .background(if (accent) Tv.Accent else Tv.Surface2)
            .then(touch)
            .semantics {
                contentDescription = description
                if (!enabled) disabled()
            },
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

/** A [KeyTile] with an icon, and a small [label] under it when the icon alone would not be clear. */
@Composable
fun KeyIcon(
    icon: ImageVector,
    description: String,
    onPress: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = 52.dp,
    label: String? = null,
    repeats: Boolean = false,
    turn: Float = 0f
) {
    KeyTile(description, onPress, modifier, enabled, height, repeats = repeats) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Icon(icon, contentDescription = null, tint = Tv.Ink, modifier = Modifier.rotate(turn).size(if (label == null) 24.dp else 20.dp))
            if (label != null) Text(label, style = TvType.Caption, color = Tv.Ink2, maxLines = 1)
        }
    }
}

/** A [KeyTile] with a text label. */
@Composable
fun KeyLabel(
    label: String,
    onPress: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    description: String = label,
    height: Dp = 52.dp,
    accent: Boolean = false
) {
    KeyTile(description, onPress, modifier, enabled, height, accent) {
        Text(label, style = TvType.Title, color = if (accent) Tv.FocusInk else Tv.Ink, maxLines = 1)
    }
}

/** An icon to tap, with a full size target around it. */
@Composable
fun IconTap(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = Tv.Ink) {
    Box(
        modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
    }
}

/** The bar at the top of a page: a back arrow, the title, and whatever belongs at the end. */
@Composable
fun BackBar(title: String, onBack: () -> Unit, modifier: Modifier = Modifier, end: @Composable () -> Unit = {}) {
    Row(
        modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        IconTap(TvIcons.Back, "Back", onBack)
        Text(title, style = TvType.Headline, color = Tv.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        end()
    }
}

/** Two or more choices side by side, with the chosen one filled. */
@Composable
fun Segments(labels: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.clip(RoundedCornerShape(12.dp)).background(Tv.Surface2)) {
        labels.forEachIndexed { index, label ->
            val chosen = index == selected
            Box(
                Modifier
                    .weight(1f)
                    .height(48.dp)
                    .selectable(selected = chosen, role = Role.Tab, onClick = { onSelect(index) })
                    .padding(4.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (chosen) Tv.Accent else Color.Transparent),
                contentAlignment = Alignment.Center
            ) {
                Text(label, style = TvType.BodyStrong, color = if (chosen) Tv.FocusInk else Tv.Ink2, maxLines = 1)
            }
        }
    }
}

/** A line that appears over the page for a moment and moves nothing. [onGone] runs when its time is up. */
@Composable
fun BriefNotice(text: String?, onGone: () -> Unit, modifier: Modifier = Modifier) {
    val gone by rememberUpdatedState(onGone)
    LaunchedEffect(text) {
        if (text == null) return@LaunchedEffect
        delay(if (text.length > 60) 5_000L else 3_000L)
        gone()
    }
    // The words stay while the notice fades out.
    var last by remember { mutableStateOf("") }
    if (text != null) last = text
    AnimatedVisibility(visible = text != null, modifier = modifier, enter = fadeIn(), exit = fadeOut()) {
        Text(
            last,
            style = TvType.BodyStrong,
            color = Tv.FocusInk,
            modifier = Modifier
                .padding(16.dp)
                .widthIn(max = 480.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Tv.Ink)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .padding(horizontal = 16.dp, vertical = 12.dp)
        )
    }
}

/**
 * A dialog for typing a short code or PIN. [length] is how many characters it takes, and [hex]
 * allows the letters A to F for the Android TV remote's code. The button turns on when the code is
 * complete, and the keyboard's own Done key does the same.
 */
@Composable
fun CodeDialog(
    title: String,
    message: String,
    length: Int,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    hex: Boolean = false,
    secret: Boolean = false,
    error: String? = null,
    busy: Boolean = false,
    confirmLabel: String = "Continue"
) {
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        runCatching { focus.requestFocus() }
        keyboard?.show()
    }
    fun submit() {
        if (text.length == length && !busy) onConfirm(text)
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = Tv.Surface2,
        titleContentColor = Tv.Ink,
        textContentColor = Tv.Ink2,
        title = { Text(title, style = TvType.Title) },
        text = {
            Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(message, style = TvType.Body, color = Tv.Ink2)
                OutlinedTextField(
                    value = text,
                    onValueChange = { new ->
                        val allowed = new.filter { if (hex) it.isDigit() || it.uppercaseChar() in 'A'..'F' else it.isDigit() }
                        text = (if (hex) allowed.uppercase() else allowed).take(length)
                    },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    enabled = !busy,
                    singleLine = true,
                    textStyle = TvType.Title,
                    visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (hex) KeyboardType.Ascii else KeyboardType.NumberPassword,
                        capitalization = if (hex) KeyboardCapitalization.Characters else KeyboardCapitalization.None,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions { submit() },
                    shape = RoundedCornerShape(12.dp),
                    colors = fieldColors()
                )
                if (busy) MessageLine("Checking...", error = false)
                if (error != null) MessageLine(error, error = true)
            }
        },
        confirmButton = {
            QuietButton(confirmLabel, onClick = { submit() }, enabled = text.length == length && !busy)
        },
        dismissButton = {
            QuietButton("Cancel", onClick = onDismiss)
        }
    )
}

/** A dialog with a message and one or two buttons. A null [dismissLabel] leaves only the first. */
@Composable
fun MessageDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissLabel: String? = "Close"
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Tv.Surface2,
        titleContentColor = Tv.Ink,
        textContentColor = Tv.Ink2,
        title = { Text(title, style = TvType.Title) },
        text = { Text(message, style = TvType.Body, color = Tv.Ink2) },
        confirmButton = { QuietButton(confirmLabel, onClick = onConfirm) },
        dismissButton = dismissLabel?.let { label -> { QuietButton(label, onClick = onDismiss) } }
    )
}

/** A row of text with a control at the end, such as a switch. */
@Composable
fun LabeledRow(label: String, modifier: Modifier = Modifier, control: @Composable () -> Unit) {
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(label, style = TvType.Body, color = Tv.Ink, modifier = Modifier.weight(1f))
        control()
    }
}
