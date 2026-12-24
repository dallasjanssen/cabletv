package com.dallas.cabletv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.dallas.cabletv.data.CastStreams
import com.dallas.cabletv.data.JellyfinClient
import com.dallas.cabletv.data.PlaybackSegment
import com.dallas.cabletv.data.SegmentKind
import com.dallas.cabletv.data.UserStateStore
import com.dallas.cabletv.data.VodItem
import com.dallas.cabletv.data.activeSegment
import com.dallas.cabletv.data.cleanDisplayName
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The TVs to cast to, or Stop casting once connected. */
@Composable
fun CastSheet(cast: CastController, onClose: () -> Unit, modifier: Modifier = Modifier) {
    DisposableEffect(cast) {
        cast.search(true)
        onDispose { cast.search(false) }
    }
    val connected = cast.deviceName
    TouchMoreSheet(
        title = if (connected == null) "Cast to a TV" else "Casting to $connected",
        body = if (connected == null && cast.tvs.isEmpty()) {
            "Looking for TVs. The phone and the TV need to be on the same network."
        } else null,
        items = if (connected != null) {
            listOf(MoreItem("Stop casting", TvIcons.Close) {
                onClose()
                cast.disconnect()
            })
        } else {
            cast.tvs.map { tv ->
                MoreItem(tv.name, TvIcons.Tv) {
                    onClose()
                    cast.connect(tv)
                }
            }
        },
        onClose = onClose,
        modifier = modifier
    )
}

private enum class CastPanel { None, Tv, Tracks }

/**
 * Where a title was when it moved between the phone and the TV. Plain fields on purpose: the player
 * that is leaving writes it, and the one arriving reads it from an effect, which runs afterwards.
 */
internal class CastHandoff {
    var positionMs: Long? = null

    /** The place handed over, once. Trying again later goes back to the saved place. */
    fun take(): Long? = positionMs.also { positionMs = null }
}

/** The phone as the remote for a movie or episode that is playing on the TV. */
@Composable
internal fun CastVodScreen(
    cast: CastController,
    item: VodItem,
    handoff: CastHandoff,
    startOver: Boolean,
    store: UserStateStore,
    jellyfin: JellyfinClient?,
    nextEpisode: VodItem?,
    onPlayNext: (VodItem) -> Unit,
    onExit: () -> Unit
) {
    val turn = rememberScreenTurn()
    var position by remember { mutableLongStateOf(0L) }
    // False until the starting place is known, and again until the TV has been given this title.
    var placed by remember { mutableStateOf(false) }
    var sent by remember { mutableStateOf(false) }
    var duration by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(true) }
    var loading by remember { mutableStateOf(true) }
    var panel by remember { mutableStateOf(CastPanel.None) }
    var streams by remember { mutableStateOf<CastStreams?>(null) }
    // False until the server has said what tracks there are, or could not.
    var ready by remember { mutableStateOf(jellyfin == null) }
    var audio by remember { mutableStateOf<Int?>(null) }
    var subtitle by remember { mutableStateOf<Int?>(null) }
    var segments by remember { mutableStateOf<List<PlaybackSegment>>(emptyList()) }
    val title = cleanDisplayName(item.seriesName ?: item.name)
    val detail = if (item.type == "Episode") {
        listOfNotNull(episodeLabel(item), item.name.takeIf { item.seriesName != null }).joinToString(" · ")
    } else {
        item.year?.toString()
    }

    // A subtitle that is not text is drawn into the picture by the server, so choosing it starts the video again.
    val burn = subtitle?.takeIf { chosen -> streams?.subtitles?.any { it.index == chosen && !it.isText } == true }

    fun save() {
        if (duration <= 0L) return
        store.saveResume(item.copy(runtimeMinutes = (duration / 60_000L).toInt()), position, duration)
    }

    LaunchedEffect(Unit) {
        val c = jellyfin ?: return@LaunchedEffect
        val found = withContext(Dispatchers.IO) { runCatching { c.castStreams(item.id) }.getOrNull() }
        streams = found
        subtitle = found?.subtitles?.firstOrNull { it.isForced && it.isText }?.index
        ready = true
        segments = withContext(Dispatchers.IO) { runCatching { c.segments(item.id) }.getOrDefault(emptyList()) }
    }

    // Loads the title, and loads it again from the same place when the sound or a drawn-in subtitle changes.
    val session = remember(cast.deviceName, ready, audio, burn) { UUID.randomUUID().toString().replace("-", "") }
    LaunchedEffect(session) {
        if (!placed) {
            val start = handoff.take() ?: if (startOver) 0L else store.resumePosition(item)
            position = start
            placed = true
            jellyfin?.let { c -> launch(Dispatchers.IO) { runCatching { c.reportStart(item.id, start) } } }
        }
        if (!ready) return@LaunchedEffect
        loading = true
        val source = streams?.mediaSourceId ?: item.id
        val text = if (jellyfin == null) emptyList() else streams?.subtitles.orEmpty().filter { it.isText }.map {
            CastSubtitle(it.index + 1L, jellyfin.subtitleUrl(item.id, source, it.index), it.name)
        }
        cast.playTitle(
            url = jellyfin?.castUrl(item.id, source, session, audio, burn) ?: item.streamUrl,
            title = title,
            subtitle = detail,
            art = item.posterUrl,
            startMs = position,
            subtitles = text,
            active = subtitle?.let { chosen -> text.firstOrNull { it.id == chosen + 1L }?.id }
        )
        sent = true
    }
    DisposableEffect(session) {
        onDispose {
            jellyfin?.let { c -> Thread { runCatching { c.stopCastEncoding(session) } }.start() }
        }
    }

    LaunchedEffect(Unit) {
        var ticks = 0
        while (true) {
            delay(500)
            // Until this title is sent, what the TV reports belongs to the one before it.
            if (!sent) continue
            val now = cast.titleProgress() ?: continue
            position = now.positionMs
            if (now.durationMs > 0L) duration = now.durationMs
            playing = now.playing
            loading = now.buffering
            if (++ticks % 20 == 0 && now.playing) {
                save()
                jellyfin?.let { c ->
                    val at = position
                    withContext(Dispatchers.IO) { runCatching { c.reportProgress(item.id, at, false) } }
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (!placed) return@onDispose
            save()
            // A title that never got going on the TV keeps the place it was handed.
            handoff.positionMs = position
            jellyfin?.let { c ->
                val at = position
                Thread { runCatching { c.reportStopped(item.id, at) } }.start()
            }
        }
    }

    val endsAtStart = remember { cast.titleEnds }
    LaunchedEffect(cast.titleEnds) {
        if (cast.titleEnds == endsAtStart) return@LaunchedEffect
        if (duration > 0L) position = duration
        if (nextEpisode != null) {
            onPlayNext(nextEpisode)
        } else {
            cast.stopTitle()
            onExit()
        }
    }

    fun leave() {
        cast.stopTitle()
        onExit()
    }

    fun seek(to: Long) {
        val target = if (duration > 0L) to.coerceIn(0L, (duration - 1000L).coerceAtLeast(0L)) else to.coerceAtLeast(0L)
        cast.seek(target)
        position = target
    }

    BackHandler { if (panel != CastPanel.None) panel = CastPanel.None else leave() }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val segment = activeSegment(segments, position)
        TouchVodControls(
            title = title,
            subtitle = cast.error?.let { "$it. Stop casting to watch here." }
                ?: listOfNotNull("Casting to ${cast.deviceName}", detail?.takeIf { it.isNotBlank() }).joinToString(" · "),
            playing = playing,
            loading = loading && cast.error == null,
            position = position,
            duration = duration,
            image = null,
            turn = turn,
            skipSegment = segment?.let { seg ->
                (if (seg.kind == SegmentKind.Intro) "Skip intro" else "Skip credits") to { seek(seg.endMs) }
            },
            actions = VodTouchActions(
                back = { leave() },
                togglePlay = { cast.togglePause() },
                skip = { seek(position + it) },
                scrub = {},
                seek = { seek(it) },
                tracks = { panel = CastPanel.Tracks },
                next = nextEpisode?.let { next -> { onPlayNext(next) } }
            ),
            onCast = { panel = CastPanel.Tv }
        )

        if (panel != CastPanel.None) {
            Box(Modifier.fillMaxSize().background(Color(0x73000000)).pictureGestures(onTap = { panel = CastPanel.None }))
        }
        val sheet = Modifier.align(Alignment.BottomCenter)
        if (panel == CastPanel.Tv) CastSheet(cast, onClose = { panel = CastPanel.None }, modifier = sheet)
        if (panel == CastPanel.Tracks) {
            val found = streams
            val items = buildList {
                if (found != null && found.audio.size > 1) {
                    val current = audio ?: (found.audio.firstOrNull { it.isDefault } ?: found.audio.first()).index
                    found.audio.forEach { track ->
                        add(MoreItem(track.name, TvIcons.Captions, if (track.index == current) "On" else null) {
                            audio = track.index
                            panel = CastPanel.None
                        })
                    }
                }
                if (found != null && found.subtitles.isNotEmpty()) {
                    add(MoreItem("Subtitles off", TvIcons.Captions, if (subtitle == null) "On" else null) {
                        subtitle = null
                        cast.showSubtitle(null)
                        panel = CastPanel.None
                    })
                    found.subtitles.forEach { track ->
                        add(MoreItem(track.name, TvIcons.Captions, if (track.index == subtitle) "On" else null) {
                            subtitle = track.index
                            if (track.isText) cast.showSubtitle(track.index + 1L)
                            panel = CastPanel.None
                        })
                    }
                }
            }
            TouchMoreSheet(
                title = "Audio and captions",
                body = if (items.isEmpty()) "There are no other tracks to choose while casting this title." else null,
                items = items,
                onClose = { panel = CastPanel.None },
                modifier = sheet
            )
        }
    }
}
