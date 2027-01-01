package com.dallas.cabletv.ui

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.OrientationEventListener
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import com.dallas.cabletv.data.LiveChannel
import com.dallas.cabletv.data.NowNext
import com.dallas.cabletv.data.cleanDisplayName
import kotlinx.coroutines.delay

// The player controls for a phone. The TV never shows anything in this file.

private val Dim = Color(0x8C000000)

// ---------------------------------------------------------------- Full screen

/** Whether the phone's screen is sideways now, and a way to turn it without turning the phone. */
class ScreenTurn(val sideways: Boolean, val turn: () -> Unit)

/**
 * Hides the system bars while a picture is sideways, and gives the player its full screen button. The
 * choice ends with the player, so other screens turn as the phone does.
 */
@Composable
fun rememberScreenTurn(): ScreenTurn {
    FullScreenWhenSideways()
    val context = LocalContext.current
    val activity = remember(context) { context.activity() }
    val config = LocalConfiguration.current
    val sideways = config.orientation == Configuration.ORIENTATION_LANDSCAPE
    val phone = config.smallestScreenWidthDp < 600
    // Turned upright by the button while the phone itself may still be held sideways.
    var uprightAsked by remember { mutableStateOf(false) }
    DisposableEffect(activity) {
        onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    // Once the phone is held upright as well, it may turn the screen by itself again.
    DisposableEffect(activity, uprightAsked, phone) {
        val listener = if (!uprightAsked || !phone || activity == null) null else object : OrientationEventListener(context) {
            override fun onOrientationChanged(orientation: Int) {
                if (!heldUpright(orientation)) return
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                uprightAsked = false
            }
        }
        listener?.enable()
        onDispose { listener?.disable() }
    }
    return ScreenTurn(sideways) {
        activity?.requestedOrientation =
            if (sideways) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        uprightAsked = sideways
    }
}

// ---------------------------------------------------------------- Buttons

/** A round button with only an icon. [label] is what a screen reader says. */
@Composable
fun TouchIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = TouchTarget,
    iconSize: Dp = 24.dp,
    color: Color = Color.Transparent
) {
    Box(
        modifier.size(size).clip(CircleShape).background(color).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Icon(icon, contentDescription = label, modifier = Modifier.size(iconSize)) }
}

@Composable
private fun TurnButton(turn: ScreenTurn) {
    TouchIconButton(if (turn.sideways) TvIcons.Shrink else TvIcons.Expand, if (turn.sideways) "Leave full screen" else "Full screen", turn.turn)
}

/** The big button in the middle. A ring turns around it while the stream loads. */
@Composable
private fun PlayPauseButton(playing: Boolean, loading: Boolean, onClick: () -> Unit) {
    Box(contentAlignment = Alignment.Center) {
        TouchIconButton(if (playing) TvIcons.Pause else TvIcons.Play, if (playing) "Pause" else "Play", onClick, size = 72.dp, iconSize = 34.dp, color = Dim)
        if (loading && playing) CircularProgressIndicator(Modifier.size(72.dp), color = Tv.Accent, strokeWidth = 3.dp)
    }
}

/** Moves back or forward. The number of seconds sits inside the arrow. */
@Composable
private fun SkipButton(seconds: Int, forward: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(56.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = "${if (forward) "Forward" else "Back"} $seconds seconds" },
        contentAlignment = Alignment.Center
    ) {
        Icon(if (forward) TvIcons.SkipForward else TvIcons.SkipBack, contentDescription = null, modifier = Modifier.size(42.dp))
        // Three digits still fit, and the size does not follow the phone's text size, because the arrow does not.
        Text(seconds.toString(), style = TvType.Badge.copy(fontSize = 10.sp, letterSpacing = 0.sp), modifier = Modifier.padding(top = 4.dp))
    }
}

/** One of the actions along the bottom: an icon over its name. */
@Composable
private fun RowScope.BottomAction(label: String, icon: ImageVector, tint: Color = Tv.Ink, onClick: () -> Unit) {
    Column(
        Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onClick),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(4.dp))
        Text(label, style = TvType.CaptionStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A short word about the picture, such as Paused, shown while the controls are hidden. */
@Composable
fun TouchStatus(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = TvType.CaptionStrong,
        modifier = modifier.padding(16.dp).clip(CircleShape).background(Tv.Scrim).padding(horizontal = 14.dp, vertical = 7.dp)
    )
}

// ---------------------------------------------------------------- Seek bar

/**
 * A seek bar for a finger. The line is thin but the whole height takes the touch. While a finger is
 * down a bubble shows the time under it, with [image] when there is one, and playback moves on release.
 */
@Composable
fun TouchSeekBar(
    position: Long,
    duration: Long,
    onScrub: (Long) -> Unit,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    image: ImageBitmap? = null
) {
    var finger by remember { mutableStateOf<Float?>(null) }
    val length by rememberUpdatedState(duration)
    val scrub by rememberUpdatedState(onScrub)
    val seek by rememberUpdatedState(onSeek)
    val inset = 8.dp
    val fraction = finger ?: if (duration > 0L) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(TouchTarget)
            // The phone's own back swipe starts at the same edges as this bar.
            .systemGestureExclusion()
            .semantics {
                contentDescription = "Position"
                stateDescription = "${formatPosition(position)} of ${formatPosition(duration)}"
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                setProgress { to ->
                    if (length <= 0L) return@setProgress false
                    seek(seekTarget(to, length))
                    true
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (length <= 0L) return@awaitEachGesture
                    down.consume()
                    fun follow(x: Float) {
                        val at = seekFraction(x, size.width.toFloat(), inset.toPx())
                        finger = at
                        scrub(seekTarget(at, length))
                    }
                    try {
                        follow(down.position.x)
                        val lifted = drag(down.id) { change ->
                            follow(change.position.x)
                            change.consume()
                        }
                        // A touch the phone took over, for its own gesture, moves nothing.
                        if (lifted) finger?.let { seek(seekTarget(it, length)) }
                    } finally {
                        finger = null
                    }
                }
            },
        contentAlignment = Alignment.CenterStart
    ) {
        val line = maxWidth - inset * 2
        val knob = if (finger != null) 20.dp else 14.dp
        ProgressBar(fraction, Modifier.padding(horizontal = inset).fillMaxWidth(), color = Tv.Accent, height = if (finger != null) 6.dp else 4.dp)
        if (duration > 0L) {
            Box(Modifier.offset(x = inset + line * fraction - knob / 2).size(knob).clip(CircleShape).background(Color.White))
        }
        if (finger != null) {
            val wide = if (image != null) 160.dp else 88.dp
            val tall = if (image != null) 124.dp else 34.dp
            Column(
                Modifier
                    .offset(x = (inset + line * fraction - wide / 2).coerceIn(0.dp, (maxWidth - wide).coerceAtLeast(0.dp)), y = -(tall / 2 + 26.dp))
                    .requiredSize(wide, tall)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Tv.Scrim),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                image?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(160.dp, 90.dp)) }
                Text(formatPosition(seekTarget(fraction, duration)), style = TvType.Section, maxLines = 1, modifier = Modifier.padding(vertical = 5.dp))
            }
        }
    }
}

// ---------------------------------------------------------------- Layout shared by live TV and movies

/** Controls over the picture: a row at the top, buttons in the middle, and the rest along the bottom. */
@Composable
private fun ControlsLayout(
    top: @Composable RowScope.() -> Unit,
    middle: @Composable () -> Unit,
    bottom: @Composable ColumnScope.() -> Unit
) {
    BoxWithConstraints(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(0f to Color(0xD9000000), 0.3f to Color(0x59000000), 0.6f to Color(0x59000000), 1f to Color(0xE6000000))
        )
    ) {
        val tall = maxHeight >= 520.dp
        val side = if (maxWidth < 600.dp) 12.dp else 24.dp
        // Upright, the buttons sit on the picture, which is in the middle of the screen. Sideways they take what is left.
        if (tall) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { middle() }
        Column(Modifier.fillMaxSize().padding(horizontal = side)) {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically, content = top)
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { if (!tall) middle() }
            Column(Modifier.fillMaxWidth().padding(bottom = if (tall) 16.dp else 6.dp), content = bottom)
        }
    }
}

// ---------------------------------------------------------------- Live TV

/** Why there is no picture, with the button that may fix it. */
class TouchProblem(val title: String, val body: String, val action: String?, val icon: ImageVector?, val onAction: () -> Unit)

/** What the live controls can do. */
class LiveTouchActions(
    val back: () -> Unit,
    val step: (Int) -> Unit,
    val togglePlay: () -> Unit,
    val seekBy: (Long) -> Unit,
    val backToLive: () -> Unit,
    /** Keeps the controls up while a finger is on the seek bar. */
    val stay: () -> Unit,
    val channels: () -> Unit,
    val guide: () -> Unit,
    val favorite: () -> Unit,
    val tracks: () -> Unit,
    val more: () -> Unit
)

/**
 * Everything for live TV in one layer over the picture. With a [problem] the middle says what went wrong,
 * and the rest stays, so another channel is always one tap away.
 */
@Composable
fun TouchLiveControls(
    channel: LiveChannel?,
    nn: NowNext?,
    isFavorite: Boolean,
    replaying: Boolean,
    player: LivePlayer,
    backSec: Int,
    forwardSec: Int,
    turn: ScreenTurn,
    problem: TouchProblem?,
    actions: LiveTouchActions,
    /** Opens the list of TVs to cast to. Null where casting is not available. */
    onCast: (() -> Unit)? = null
) {
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var behind by remember { mutableStateOf(!player.atLiveEdge()) }
    // Not everything the player knows is watched by the screen, so it is read twice a second while the controls show.
    LaunchedEffect(player, player.playing) {
        while (true) {
            position = player.exo.currentPosition.coerceAtLeast(0L)
            duration = player.exo.duration.let { if (it != C.TIME_UNSET && it > 0L) it else 0L }
            behind = !player.atLiveEdge()
            delay(500)
        }
    }
    val now = nn?.now
    val away = problem == null && (replaying || behind)

    @Composable
    fun Channel(delta: Int) = TouchIconButton(
        if (delta > 0) TvIcons.ChevronUp else TvIcons.ChevronDown,
        if (delta > 0) "Channel up" else "Channel down",
        { actions.step(delta) }, size = 56.dp, iconSize = 32.dp, color = Dim
    )

    ControlsLayout(
        top = {
            TouchIconButton(TvIcons.Back, "Back", actions.back)
            if (channel != null) {
                Spacer(Modifier.width(4.dp))
                ChannelLogo(channel, Modifier.size(60.dp, 36.dp), compact = true)
                Spacer(Modifier.width(10.dp))
            }
            Column(Modifier.weight(1f)) {
                if (channel != null) {
                    Row {
                        Text(channel.number.toString(), style = TvType.Section, color = Tv.Accent, maxLines = 1)
                        Spacer(Modifier.width(7.dp))
                        Text(channel.name, style = TvType.Section, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(now?.title ?: "No guide information", style = TvType.Small, color = Tv.Ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (onCast != null) TouchIconButton(TvIcons.Cast, "Cast to a TV", onCast)
            TurnButton(turn)
        },
        middle = {
            if (problem != null) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(problem.title, style = TvType.Title, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(4.dp))
                    Text(problem.body, style = TvType.Body, color = Tv.Ink2, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 460.dp))
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (channel != null) Channel(-1)
                        if (problem.action != null) PillButton(problem.action, problem.onAction, icon = problem.icon)
                        if (channel != null) Channel(1)
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (away) 10.dp else 28.dp)) {
                    Channel(-1)
                    if (away) SkipButton(backSec, forward = false) { actions.seekBy(-backSec * 1000L) }
                    PlayPauseButton(player.playing, player.buffering, actions.togglePlay)
                    if (away) SkipButton(forwardSec, forward = true) { actions.seekBy(forwardSec * 1000L) }
                    Channel(1)
                }
            }
        },
        bottom = {
            if (channel == null) return@ControlsLayout
            if (replaying && problem == null && duration > 0L) {
                TouchSeekBar(position, duration, onScrub = { actions.stay() }, onSeek = { actions.seekBy(it - player.exo.currentPosition) })
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 28.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val status = when {
                    replaying -> if (duration > 0L) "Replay  ${formatPosition(position)} of ${formatPosition(duration)}" else "Replay"
                    problem != null -> null
                    !player.playing -> "Paused"
                    behind -> "Behind live"
                    else -> null
                }
                if (status != null) {
                    Text(status, style = TvType.SmallStrong, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                } else {
                    if (problem == null) {
                        LivePill()
                        Spacer(Modifier.width(10.dp))
                    }
                    if (now != null) {
                        Text(formatRange(now), style = TvType.Small, color = Tv.Ink2, maxLines = 1)
                        Spacer(Modifier.width(10.dp))
                        ProgressBar(progressOf(now), Modifier.weight(1f))
                        Spacer(Modifier.width(10.dp))
                        Text(timeLeft(now), style = TvType.Small, color = Tv.Ink2, maxLines = 1)
                    }
                }
                if (replaying || away) PillButton("Back to live", actions.backToLive, icon = TvIcons.Replay)
            }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth()) {
                BottomAction("Channels", TvIcons.List, onClick = actions.channels)
                BottomAction("Guide", TvIcons.Guide, onClick = actions.guide)
                BottomAction("Favorite", if (isFavorite) TvIcons.StarFilled else TvIcons.Star, if (isFavorite) Tv.Accent else Tv.Ink, actions.favorite)
                BottomAction("Captions", TvIcons.Captions, onClick = actions.tracks)
                BottomAction("More", TvIcons.More, onClick = actions.more)
            }
        }
    )
}

/** One row in the More sheet. [value] is a setting's current choice, and such a row leaves the sheet open. */
class MoreItem(val label: String, val icon: ImageVector, val value: String? = null, val onClick: () -> Unit)

/** The less used actions, over the bottom of the screen. Sideways they sit in two columns. */
@Composable
fun TouchMoreSheet(title: String, body: String?, items: List<MoreItem>, onClose: () -> Unit, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 600.dp) 2 else 1
        val cap = maxHeight * 0.9f
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = cap)
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .background(Tv.Surface)
                .keepTaps()
                .padding(horizontal = 12.dp)
        ) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = TvType.Title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 12.dp))
                TouchIconButton(TvIcons.Close, "Close", onClose)
            }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
                if (!body.isNullOrBlank()) {
                    Text(body, style = TvType.Small, color = Tv.Ink2, maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 8.dp))
                }
                items.chunked(columns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { item ->
                            Row(
                                Modifier
                                    .weight(1f)
                                    .heightIn(min = 52.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(role = Role.Button, onClick = item.onClick)
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(item.icon, contentDescription = null, tint = Tv.Ink2, modifier = Modifier.size(22.dp))
                                Spacer(Modifier.width(16.dp))
                                Text(item.label, style = TvType.Section, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                item.value?.let { Text(it, style = TvType.BodyStrong, color = Tv.Accent, maxLines = 1) }
                            }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

/**
 * The channel list over the left of the picture. A tap on a channel is the choice. The category at the top
 * opens the list of categories in its place. [guide] is null where shows are not needed.
 */
@Composable
fun TouchChannelList(
    channels: List<LiveChannel>,
    currentIndex: Int,
    favorites: Set<String>,
    recents: List<String>,
    guide: GuideData?,
    group: String,
    onGroupChange: (String) -> Unit,
    pinnedGroups: Set<String>,
    onTogglePin: (String) -> Unit,
    onPick: (Int) -> Unit,
    onClose: () -> Unit
) {
    var picking by remember { mutableStateOf(false) }
    val groups = remember(channels) { groupsOf(channels) }
    val indexById = remember(channels) { channels.withIndex().associate { it.value.id to it.index } }
    val shown: List<Int> = remember(group, channels, favorites, recents) {
        channelsIn(group, channels, favorites, recents).mapNotNull { indexById[it.id] }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(group) { listState.scrollToItem((shown.indexOf(currentIndex) - 2).coerceAtLeast(0)) }
    BackHandler(enabled = picking) { picking = false }

    if (picking) {
        Box(Modifier.keepTaps()) {
            CategoryPanel(
                title = "Categories",
                items = categoryItems(groups, pinnedGroups),
                selected = group,
                countOf = { g -> channelsIn(g, channels, favorites, recents).size },
                onPick = { g ->
                    onGroupChange(g)
                    picking = false
                },
                onClose = { picking = false },
                pinned = pinnedGroups,
                onTogglePin = onTogglePin
            )
        }
        return
    }
    BoxWithConstraints {
        Column(Modifier.keepTaps().width(minOf(360.dp, maxWidth * 0.88f)).fillMaxHeight().background(Tv.Scrim)) {
            Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Channels", style = TvType.Title, modifier = Modifier.weight(1f))
                TouchIconButton(TvIcons.Close, "Close", onClose)
            }
            Row(
                Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 8.dp)
                    .fillMaxWidth()
                    .heightIn(min = TouchTarget)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Tv.Surface2)
                    .clickable(role = Role.Button, onClickLabel = "Choose a category") { picking = true }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(cleanDisplayName(group), style = TvType.BodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text("${shown.size}", style = TvType.Small, color = Tv.Ink3)
                Spacer(Modifier.width(8.dp))
                Icon(TvIcons.ChevronDown, contentDescription = null, modifier = Modifier.size(18.dp))
            }
            if (shown.isEmpty()) {
                Text(
                    when (group) {
                        GROUP_FAVORITES -> "No favorites yet. Tap Favorite while watching a channel."
                        GROUP_RECENT -> "Channels you watch show up here."
                        else -> "No channels in this category."
                    },
                    style = TvType.Body,
                    color = Tv.Ink2,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
                )
            }
            LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 12.dp)) {
                itemsIndexed(shown, key = { _, i -> channels[i].id }) { _, i ->
                    val ch = channels[i]
                    val now = guide?.nowNext(ch)?.now
                    val playing = i == currentIndex
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 60.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (playing) Tv.AccentSoft else Color.Transparent)
                            .clickable(role = Role.Button) { onPick(i) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(ch.number.toString(), style = TvType.SmallStrong, color = if (playing) Tv.Accent else Tv.Ink3, maxLines = 1, modifier = Modifier.width(38.dp))
                        ChannelLogo(ch, Modifier.size(56.dp, 32.dp), compact = true)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(ch.name, style = TvType.BodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (guide != null) {
                                Text(now?.title ?: "No guide information", style = TvType.Caption, color = Tv.Ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (now != null) {
                                Spacer(Modifier.height(5.dp))
                                ProgressBar(progressOf(now), Modifier.fillMaxWidth(), height = 3.dp)
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Movies and shows

/** What the movie controls can do. */
class VodTouchActions(
    val back: () -> Unit,
    val togglePlay: () -> Unit,
    val skip: (Long) -> Unit,
    val scrub: (Long) -> Unit,
    val seek: (Long) -> Unit,
    val tracks: () -> Unit,
    val next: (() -> Unit)?,
    val speed: (() -> Unit)? = null,
    val chapters: (() -> Unit)? = null
)

/** The controls for a movie or an episode. [skipSegment] is a button such as Skip intro, while that part plays. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TouchVodControls(
    title: String,
    subtitle: String?,
    playing: Boolean,
    loading: Boolean,
    position: Long,
    duration: Long,
    image: ImageBitmap?,
    turn: ScreenTurn,
    skipSegment: Pair<String, () -> Unit>?,
    actions: VodTouchActions,
    onCast: (() -> Unit)? = null
) {
    ControlsLayout(
        top = {
            TouchIconButton(TvIcons.Back, "Back", actions.back)
            Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                Text(title, style = TvType.Section, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!subtitle.isNullOrBlank()) Text(subtitle, style = TvType.Small, color = Tv.Ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (onCast != null) TouchIconButton(TvIcons.Cast, "Cast to a TV", onCast)
            TurnButton(turn)
        },
        middle = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                SkipButton(10, forward = false) { actions.skip(-10_000L) }
                PlayPauseButton(playing, loading, actions.togglePlay)
                SkipButton(10, forward = true) { actions.skip(10_000L) }
            }
        },
        bottom = {
            TouchSeekBar(position, duration, actions.scrub, actions.seek, image = image)
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 8.dp)) {
                Text(formatPosition(position), style = TvType.SmallStrong)
                Spacer(Modifier.weight(1f))
                if (duration > 0L) Text(formatPosition(duration), style = TvType.Small, color = Tv.Ink2)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (skipSegment != null) PillButton(skipSegment.first, skipSegment.second, icon = TvIcons.Next)
                PillButton("Audio and captions", actions.tracks, icon = TvIcons.Captions)
                actions.speed?.let { PillButton("Speed", it) }
                actions.chapters?.let { PillButton("Chapters", it, icon = TvIcons.List) }
                actions.next?.let { PillButton("Next episode", it, icon = TvIcons.Next) }
            }
        }
    )
}
