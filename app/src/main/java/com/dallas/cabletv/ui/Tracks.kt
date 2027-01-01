package com.dallas.cabletv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.ui.AspectRatioFrameLayout
import com.dallas.cabletv.data.SubtitleStyle
import com.dallas.cabletv.data.TitleTrack

/** The tracks of a Jellyfin title that the player does not have, for [TrackPanel]. */
class ServerTracks(
    val converting: Boolean,
    val audio: List<TitleTrack>,
    val audioIndex: Int?,
    val subtitles: List<TitleTrack>,
    /** The subtitle that is part of the picture, which the player cannot see. */
    val drawnSubtitle: Int?,
    val onAudio: (TitleTrack) -> Unit,
    val onSubtitle: (TitleTrack) -> Unit
)

/** One choice in the audio and captions panel. */
private class TrackChoice(val group: Tracks.Group, val index: Int, val label: String, val selected: Boolean)

private fun labelOf(format: Format, position: Int): String {
    val lang = format.language?.let { code ->
        runCatching { java.util.Locale.forLanguageTag(code).displayLanguage }.getOrNull()?.takeIf { it.isNotBlank() && it != code }
    }
    return format.label ?: lang ?: format.language?.uppercase() ?: "Track ${position + 1}"
}

private fun choicesOf(player: Player, type: Int): List<TrackChoice> {
    val out = mutableListOf<TrackChoice>()
    player.currentTracks.groups.forEach { group ->
        if (group.type == type) {
            for (i in 0 until group.length) {
                if (group.isTrackSupported(i)) {
                    out += TrackChoice(group, i, labelOf(group.getTrackFormat(i), out.size), group.isTrackSelected(i))
                }
            }
        }
    }
    return out
}

/**
 * Audio language, captions and picture size, read from what the stream actually offers.
 * Used by live TV and by movies and shows.
 */
@Composable
fun TrackPanel(
    player: Player,
    resizeMode: Int,
    onResize: (Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onAudioLanguage: (String?) -> Unit = {},
    onCaptions: (enabled: Boolean, language: String?) -> Unit = { _, _ -> },
    /** Subtitle size and background. Only movies and shows offer these, so live TV passes null and sees no rows. */
    subtitleStyle: SubtitleStyle? = null,
    onSubtitleStyle: ((SubtitleStyle) -> Unit)? = null,
    /** Tracks that Jellyfin has to convert or fetch. Choosing one loads the title again at the same place. */
    server: ServerTracks? = null
) {
    BackHandler { onClose() }
    var tick by remember { mutableIntStateOf(0) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) { tick++ }
            override fun onTrackSelectionParametersChanged(parameters: androidx.media3.common.TrackSelectionParameters) { tick++ }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    // A converted stream carries one audio track, so the server's list stands in for the player's.
    val audio = remember(tick, server) { if (server?.converting == true) emptyList() else choicesOf(player, C.TRACK_TYPE_AUDIO) }
    val serverAudio = server?.audio.orEmpty()
    val captions = remember(tick) { choicesOf(player, C.TRACK_TYPE_TEXT) }
    val textDisabled = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
    val captionsOff = (textDisabled || captions.none { it.selected }) && server?.drawnSubtitle == null
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { first.requestFocus() }
    }

    fun pick(type: Int, choice: TrackChoice) {
        val format = choice.group.getTrackFormat(choice.index)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(type, false)
            .setOverrideForType(TrackSelectionOverride(choice.group.mediaTrackGroup, listOf(choice.index)))
            .build()
        if (type == C.TRACK_TYPE_AUDIO) onAudioLanguage(format.language) else onCaptions(true, format.language)
        tick++
    }

    val touch = LocalTouch.current
    // A row from Settings, given a finger's height on a phone.
    @Composable
    fun Tall(row: @Composable () -> Unit) {
        if (touch) Box(Modifier.heightIn(min = TouchTarget), propagateMinConstraints = true) { row() } else row()
    }

    SidePanel("Audio and captions", modifier.width(340.dp).then(if (touch) Modifier.keepTaps() else Modifier)) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 12.dp)) {
            item { SectionLabel("Audio", Modifier.padding(start = 12.dp, top = 4.dp, bottom = 6.dp)) }
            if (audio.size <= 1 && serverAudio.isEmpty()) {
                item { ChoiceRow(audio.firstOrNull()?.label ?: "Default", selected = true, modifier = Modifier.focusRequester(first)) {} }
            } else {
                audio.forEachIndexed { i, c ->
                    item { ChoiceRow(c.label, c.selected, if (i == 0) Modifier.focusRequester(first) else Modifier) { pick(C.TRACK_TYPE_AUDIO, c) } }
                }
                serverAudio.forEachIndexed { i, t ->
                    item {
                        ChoiceRow(t.label, t.index == server?.audioIndex, if (i == 0 && audio.isEmpty()) Modifier.focusRequester(first) else Modifier) {
                            server?.onAudio?.invoke(t)
                        }
                    }
                }
            }
            item { SectionLabel("Captions", Modifier.padding(start = 12.dp, top = 14.dp, bottom = 6.dp)) }
            item {
                ChoiceRow("Off", captionsOff) {
                    onCaptions(false, null)
                    tick++
                }
            }
            captions.forEach { c -> item { ChoiceRow(c.label, c.selected && !captionsOff) { pick(C.TRACK_TYPE_TEXT, c) } } }
            server?.subtitles.orEmpty().forEach { t ->
                item { ChoiceRow(t.label, t.index == server?.drawnSubtitle) { server?.onSubtitle?.invoke(t) } }
            }
            if (captions.isEmpty() && server?.subtitles.isNullOrEmpty()) {
                item { Text("This stream has no captions.", style = TvType.Small, color = Tv.Ink3, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) }
            }
            if (subtitleStyle != null && onSubtitleStyle != null) {
                item { SectionLabel("Subtitle style", Modifier.padding(start = 12.dp, top = 14.dp, bottom = 6.dp)) }
                item {
                    Tall {
                        CycleRow("Size", subtitleStyle.size.label) {
                            onSubtitleStyle(subtitleStyle.copy(size = subtitleStyle.size.next()))
                        }
                    }
                }
                item {
                    Tall {
                        CycleRow("Background", subtitleStyle.look.label) {
                            onSubtitleStyle(subtitleStyle.copy(look = subtitleStyle.look.next()))
                        }
                    }
                }
            }
            item { SectionLabel("Picture", Modifier.padding(start = 12.dp, top = 14.dp, bottom = 6.dp)) }
            item { ChoiceRow("Fit to screen", resizeMode == AspectRatioFrameLayout.RESIZE_MODE_FIT) { onResize(AspectRatioFrameLayout.RESIZE_MODE_FIT) } }
            item { ChoiceRow("Fill screen", resizeMode == AspectRatioFrameLayout.RESIZE_MODE_FILL) { onResize(AspectRatioFrameLayout.RESIZE_MODE_FILL) } }
            item { ChoiceRow("Zoom", resizeMode == AspectRatioFrameLayout.RESIZE_MODE_ZOOM) { onResize(AspectRatioFrameLayout.RESIZE_MODE_ZOOM) } }
        }
        if (touch) PillButton("Done", onClose, modifier = Modifier.padding(horizontal = 24.dp).padding(top = 10.dp).fillMaxWidth())
    }
}

/** A row in a list of options. The chosen one has an amber check. */
@Composable
fun ChoiceRow(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Focusable(onClick = onClick, modifier = modifier.fillMaxWidth().heightIn(min = tapHeight(42.dp)), shape = RoundedCornerShape(9.dp), contentAlignment = Alignment.CenterStart) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = TvType.BodyStrong, modifier = Modifier.weight(1f), maxLines = 1)
            if (selected) Icon(TvIcons.Check, contentDescription = "Selected", tint = if (LocalFocused.current) Tv.FocusInk else Tv.Accent, modifier = Modifier.size(18.dp))
        }
    }
}
