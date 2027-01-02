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
import androidx.compose.ui.platform.LocalContext
import com.dallas.cabletv.data.CastStreams
import com.dallas.cabletv.data.JellyfinClient
import com.dallas.cabletv.data.PlaybackSegment
import com.dallas.cabletv.data.SegmentAction
import com.dallas.cabletv.data.UserStateStore
import com.dallas.cabletv.data.VodItem
import com.dallas.cabletv.data.VodPrefs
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

/** The sound and subtitles last picked, by name, so the next episode starts the same way. */
internal class CastChoice {
    var audio: String? = null
    var subtitle: String? = null
    var subtitlesOff = false

    fun audioIn(streams: CastStreams): Int? = streams.audio.firstOrNull { it.name == audio }?.index

    fun subtitleIn(streams: CastStreams): Int? {
        if (subtitlesOff) return null
        return (streams.subtitles.firstOrNull { it.name == subtitle }
            ?: streams.subtitles.firstOrNull { it.isForced && it.isText })?.index
    }
}

/** How many episodes are handed to the TV ahead of the one playing. */
private const val QUEUE_AHEAD = 10

private fun castKey(item: VodItem) = "${item.source}:${item.id}"

private fun castDetail(item: VodItem): String? =
    if (item.type == "Episode") {
        listOfNotNull(episodeLabel(item), item.name.takeIf { item.seriesName != null }).joinToString(" · ")
    } else {
        item.year?.toString()
    }

private fun castTitle(
    item: VodItem,
    jellyfin: JellyfinClient?,
    streams: CastStreams?,
    session: String,
    audio: Int?,
    subtitle: Int?
): CastTitle {
    val source = streams?.mediaSourceId ?: item.id
    val text = if (jellyfin == null) emptyList() else streams?.subtitles.orEmpty().filter { it.isText }.map {
        CastSubtitle(it.index + 1L, jellyfin.subtitleUrl(item.id, source, it.index), it.name)
    }
    // A subtitle that is not text is drawn into the picture by the server.
    val burn = subtitle?.takeIf { chosen -> streams?.subtitles?.any { it.index == chosen && !it.isText } == true }
    return CastTitle(
        key = castKey(item),
        session = session,
        url = jellyfin?.castUrl(item.id, source, session, audio, burn) ?: item.streamUrl,
        title = cleanDisplayName(item.seriesName ?: item.name),
        subtitle = castDetail(item),
        art = item.posterUrl,
        subtitles = text,
        active = subtitle?.let { chosen -> text.firstOrNull { it.id == chosen + 1L }?.id }
    )
}

private fun newSession() = UUID.randomUUID().toString().replace("-", "")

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
    following: List<VodItem>,
    choice: CastChoice,
    onPlayNext: (VodItem) -> Unit,
    onExit: () -> Unit
) {
    val turn = rememberScreenTurn()
    val nextEpisode = following.firstOrNull()
    val key = castKey(item)
    // The TV went on to this episode by itself, so it is already playing and is not sent again.
    val adopted = remember { cast.titleKey == key }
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
    val context = LocalContext.current
    val vodPrefs = remember { VodPrefs(context) }
    val toSkip = remember(segments) { segments.filter { vodPrefs.segmentAction(it.kind) == SegmentAction.Skip } }
    var skipped by remember { mutableStateOf(emptySet<PlaybackSegment>()) }
    val title = cleanDisplayName(item.seriesName ?: item.name)
    val detail = castDetail(item)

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
        if (found != null) {
            subtitle = choice.subtitleIn(found)
            if (adopted) cast.showSubtitle(subtitle?.let { it + 1L }) else audio = choice.audioIn(found)
        }
        ready = true
        segments = withContext(Dispatchers.IO) { runCatching { c.segments(item.id) }.getOrDefault(emptyList()) }
            .filter { vodPrefs.segmentAction(it.kind) != SegmentAction.Ignore }
    }

    // Loads the title, and loads it again from the same place when the sound or a drawn-in subtitle changes.
    val session = remember(cast.deviceName, ready, audio, burn) {
        cast.titleSession.takeIf { adopted && audio == null && burn == null } ?: newSession()
    }
    LaunchedEffect(session) {
        if (!placed) {
            val start = handoff.take() ?: if (adopted || startOver) 0L else store.resumePosition(item)
            position = start
            placed = true
            jellyfin?.let { c -> launch(Dispatchers.IO) { runCatching { c.reportStart(item.id, start) } } }
        }
        if (adopted && audio == null && burn == null) {
            sent = true
            return@LaunchedEffect
        }
        if (!ready) return@LaunchedEffect
        loading = true
        val sound = audio ?: streams?.let { choice.audioIn(it) }
        cast.playTitle(castTitle(item, jellyfin, streams, session, sound, subtitle), position)
        sent = true
    }
    // Hands the TV the episodes after this one, once this one is playing.
    LaunchedEffect(session, following.firstOrNull()?.id) {
        // Adding to the queue before the TV has this title would be lost.
        while (!sent || cast.titleKey != key || cast.titleProgress() == null) delay(500)
        val ahead = following.take(QUEUE_AHEAD)
        val titles = withContext(Dispatchers.IO) {
            ahead.map { episode ->
                val found = jellyfin?.let { c -> runCatching { c.castStreams(episode.id) }.getOrNull() }
                castTitle(
                    episode, jellyfin, found, newSession(),
                    found?.let { choice.audioIn(it) }, found?.let { choice.subtitleIn(it) }
                )
            }
        }
        cast.queueTitles(titles)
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
            if (!sent || cast.titleKey != key) continue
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

    // The TV moved on to a queued episode. This one, and any it passed while the phone was away, are watched.
    LaunchedEffect(cast.titleKey, sent) {
        val now = cast.titleKey ?: return@LaunchedEffect
        if (!sent || now == key) return@LaunchedEffect
        val reached = following.indexOfFirst { castKey(it) == now }
        if (reached < 0) return@LaunchedEffect
        if (duration > 0L) position = duration
        following.take(reached).forEach { passed ->
            val length = (passed.runtimeMinutes ?: 0) * 60_000L
            if (length > 0L) {
                store.saveResume(passed, length, length)
                jellyfin?.let { c -> Thread { runCatching { c.reportStopped(passed.id, length) } }.start() }
            }
        }
        onPlayNext(following[reached])
    }

    LaunchedEffect(cast.finishedKey) {
        if (cast.finishedKey != key) return@LaunchedEffect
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

    val due = activeSegment(segments, position)?.takeIf { it in toSkip && it !in skipped && sent && duration > 0L }
    LaunchedEffect(due) {
        if (due != null) {
            skipped = skipped + due
            seek(due.endMs)
        }
    }

    BackHandler { if (panel != CastPanel.None) panel = CastPanel.None else leave() }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // One to skip by itself has no button until it was skipped once and played again.
        val segment = activeSegment(segments, position)?.takeIf { it !in toSkip || it in skipped }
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
                seg.kind.skipLabel to { seek(seg.endMs) }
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
                    val current = audio ?: choice.audioIn(found) ?: (found.audio.firstOrNull { it.isDefault } ?: found.audio.first()).index
                    found.audio.forEach { track ->
                        add(MoreItem(track.name, TvIcons.Captions, if (track.index == current) "On" else null) {
                            audio = track.index
                            choice.audio = track.name
                            panel = CastPanel.None
                        })
                    }
                }
                if (found != null && found.subtitles.isNotEmpty()) {
                    add(MoreItem("Subtitles off", TvIcons.Captions, if (subtitle == null) "On" else null) {
                        subtitle = null
                        choice.subtitlesOff = true
                        cast.showSubtitle(null)
                        panel = CastPanel.None
                    })
                    found.subtitles.forEach { track ->
                        add(MoreItem(track.name, TvIcons.Captions, if (track.index == subtitle) "On" else null) {
                            subtitle = track.index
                            choice.subtitle = track.name
                            choice.subtitlesOff = false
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
