package com.dallas.cabletv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import com.dallas.cabletv.data.Chapter
import com.dallas.cabletv.data.chapterAt

/** The list open beside a movie or show. */
internal enum class VodPanel { Tracks, Speed, Chapters }

internal val PLAYBACK_SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

/** "1x", "1.5x", "1.25x". */
internal fun speedLabel(speed: Float): String = speed.toString().removeSuffix(".0") + "x"

/** [stuck] is true when the sound is going to a receiver as it is, which cannot be sped up. */
@Composable
internal fun SpeedPanel(speed: Float, stuck: Boolean, onPick: (Float) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    PickPanel(
        title = "Playback speed",
        labels = PLAYBACK_SPEEDS.map { if (it == 1f) "Normal" else speedLabel(it) },
        chosen = PLAYBACK_SPEEDS.indexOf(speed),
        note = if (stuck) "This title's sound goes straight to your receiver, so its speed cannot change." else null,
        onPick = { onPick(PLAYBACK_SPEEDS[it]) },
        onClose = onClose,
        modifier = modifier
    )
}

@Composable
internal fun ChapterPanel(chapters: List<Chapter>, positionMs: Long, onPick: (Chapter) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    PickPanel(
        title = "Chapters",
        labels = chapters.map { "${formatPosition(it.startMs)}  ${it.name}" },
        chosen = chapterAt(chapters, positionMs),
        note = null,
        onPick = { onPick(chapters[it]) },
        onClose = onClose,
        modifier = modifier
    )
}

/** A list with one choice marked, which opens on that choice. */
@Composable
private fun PickPanel(
    title: String,
    labels: List<String>,
    chosen: Int,
    note: String?,
    onPick: (Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier
) {
    BackHandler { onClose() }
    val touch = LocalTouch.current
    // Where the list opens. Playback moves the mark along, but not the remote's place in the list.
    val start = remember { chosen.coerceAtLeast(0) }
    val first = remember { FocusRequester() }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (start - 2).coerceAtLeast(0))
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { first.requestFocus() }
    }
    SidePanel(title, modifier.width(340.dp).then(if (touch) Modifier.keepTaps() else Modifier)) {
        if (note != null) {
            Text(note, style = TvType.Small, color = Tv.Ink3, modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 10.dp))
        }
        LazyColumn(Modifier.weight(1f), state = list, contentPadding = PaddingValues(horizontal = 12.dp)) {
            itemsIndexed(labels) { i, label ->
                ChoiceRow(label, i == chosen, if (i == start) Modifier.focusRequester(first) else Modifier) { onPick(i) }
            }
        }
        if (touch) PillButton("Done", onClose, modifier = Modifier.padding(horizontal = 24.dp).padding(top = 10.dp).fillMaxWidth())
    }
}
