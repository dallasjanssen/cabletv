package com.dallas.cabletv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dallas.cabletv.data.EpgCache
import com.dallas.cabletv.data.LiveChannel
import com.dallas.cabletv.data.PlayerOptions
import com.dallas.cabletv.data.Program
import com.dallas.cabletv.data.cleanDisplayName
import com.dallas.cabletv.data.guideSelection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.TimeZone
import kotlin.math.roundToInt

/** A row holds a two line title and its time. It grows with the system's text size. */
private const val TOUCH_ROW_DP = 56f

/** How wide half an hour is. */
private const val TOUCH_SLOT_DP = 96f

private val RULER_HEIGHT = 28.dp

/** The narrowest cell that shows its title. Narrower ones are still there to tap. */
private val MIN_TITLE = 40.dp

/** Narrower cells keep the title on one line, because two would break it inside a word. */
private val TWO_LINE_TITLE = 80.dp

private val CELL_TITLE = TvType.SmallStrong.copy(lineHeight = 16.sp)
private val CELL_TIME = TvType.Caption.copy(lineHeight = 14.sp)
private val CHANNEL_NAME = TvType.SmallStrong.copy(lineHeight = 15.sp)

/** The row's fill for a show that is on now, and for any other. */
private val ON_NOW = Tv.Surface3
private val OFF_NOW = Tv.Surface

/**
 * Where the phone's guide is in time. [start] is the time at the grid's left edge. The rows, the time
 * ruler and the line for now all draw from it, so they move together. Most of a swipe only redraws: cells
 * are built again only when [stretch] changes, once every half hour.
 */
@Stable
private class GuideTimeline(start: Long, earliest: Long, latest: Long) {
    var start by mutableLongStateOf(start.coerceIn(earliest, maxOf(earliest, latest)))
        private set
    var slotPx by mutableFloatStateOf(1f)
        private set
    private var span by mutableLongStateOf(4 * SLOT)
    private var earliest = earliest
    private var latest = latest

    val stretch by derivedStateOf { stretchAround(this.start, span, TimeZone.getDefault()) }

    val scroll = ScrollableState { px ->
        val next = scrolledStart(this.start, px, slotPx, this.earliest, this.latest)
        // At either end only part of the swipe is used, which stops a fling there.
        val used = if (next == this.earliest || next == this.latest) timeToPx(next - this.start, slotPx) else px
        this.start = next
        used
    }

    /** Takes the size of the screen and the guide's two ends, which move on with the clock. */
    fun fit(slotPx: Float, widthPx: Float, earliest: Long, lastWindow: Long) {
        this.slotPx = slotPx
        span = pxToTime(widthPx, slotPx).coerceAtLeast(SLOT)
        this.earliest = earliest
        latest = latestStart(earliest, lastWindow, span)
        start = start.coerceIn(earliest, latest)
    }

    /** Slides to the half hour [time] is in. */
    suspend fun glideTo(time: Long) {
        val target = windowFor(time, TimeZone.getDefault(), earliest, latest)
        // Also stops a fling that is still going.
        scroll.scroll { start = glideStart(start, target, span) }
        scroll.animateScrollBy(timeToPx(target - start, slotPx))
        start = target
    }
}

/** A programme whose choices are open. */
private data class TouchPick(val channel: LiveChannel, val program: Program)

/**
 * The guide on a phone. Swiping sideways moves through time and swiping up or down moves through the
 * channels. A tap plays what is on now and opens the choices for anything else. Holding a programme always
 * opens its choices, and holding a channel name opens the channel's menu.
 */
@Composable
internal fun TouchGuide(
    nav: NavActions,
    channels: List<LiveChannel>,
    currentId: String?,
    favorites: Set<String>,
    recents: List<String>,
    guide: GuideData,
    loading: Boolean,
    group: String,
    onGroupChange: (String) -> Unit,
    onWatch: (LiveChannel) -> Unit,
    onReplay: (LiveChannel, Program) -> Unit,
    onRemind: (LiveChannel, Program) -> Unit,
    onRecord: (LiveChannel, Program) -> Unit,
    onToggleFavorite: (LiveChannel) -> Unit,
    pinnedGroups: Set<String>,
    onTogglePin: (String) -> Unit,
    onPreviewBounds: (Rect?) -> Unit,
    showToast: (String) -> Unit,
    guideRefreshing: Boolean,
    onRefreshGuide: () -> Unit,
    options: PlayerOptions,
    groups: List<String>,
    customGroups: Map<String, List<String>>,
    watchCounts: Map<String, Int>
) {
    // The rows need the room, so there is no preview and the picture is not drawn here.
    LaunchedEffect(Unit) { onPreviewBounds(null) }

    val rows = remember(channels, group, favorites, recents, customGroups, options.sortByWatchTime, watchCounts) {
        val list = rowsFor(group, channels, favorites, recents, customGroups)
        if (options.sortByWatchTime) sortGuideRows(list, watchCounts) else list
    }
    val groupCounts = remember(channels, favorites, recents, customGroups) { HashMap<String, Int>() }
    val now = rememberNow(30_000L)
    val firstWindow = localSlotStart(now, TimeZone.getDefault().getOffset(now).toLong())
    val earliest = firstWindow - EpgCache.retainedBehindMs()
    val lastWindow = firstWindow + EpgCache.AHEAD_MS
    val timeline = remember { GuideTimeline(firstWindow, earliest, lastWindow) }
    val scope = rememberCoroutineScope()
    val playingRow = { rows.indexOfFirst { it.id == currentId } }
    val listState = rememberLazyListState((playingRow() - 1).coerceAtLeast(0))

    var showCategories by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<LiveChannel?>(null) }
    var picked by remember { mutableStateOf<TouchPick?>(null) }

    // Channels can arrive after the guide opens. The first ones bring the channel playing into view.
    var hadRows by remember { mutableStateOf(rows.isNotEmpty()) }
    LaunchedEffect(rows.isEmpty()) {
        if (rows.isNotEmpty() && !hadRows) listState.scrollToItem((playingRow() - 1).coerceAtLeast(0))
        hadRows = rows.isNotEmpty()
    }

    fun goTo(time: Long) {
        scope.launch { timeline.glideTo(time) }
    }

    fun choose(ch: LiveChannel, choice: TouchChoice, p: Program) {
        picked = null
        when (choice) {
            TouchChoice.WatchNow -> onWatch(ch)
            TouchChoice.FromStart -> onReplay(ch, p)
            TouchChoice.Remind -> onRemind(ch, p)
            TouchChoice.Record -> onRecord(ch, p)
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        TabScaffold(
            Tab.Guide,
            nav,
            modifier = Modifier.background(Tv.Bg),
            backEnabled = !showCategories && menuFor == null && picked == null
        ) { narrow ->
            val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val side = if (narrow) 12.dp else 16.dp
            val chanW = (if (narrow) 108.dp else 176.dp) * scale.coerceAtMost(1.2f)
            val slotW = TOUCH_SLOT_DP.dp * scale.coerceAtMost(1.3f)
            val rowH = (TOUCH_ROW_DP * scale).dp
            Column(Modifier.fillMaxSize().padding(top = underTabs(52.dp))) {
                TouchHeader(
                    narrow = narrow,
                    category = cleanDisplayName(group),
                    now = now,
                    refreshing = guideRefreshing,
                    onCategories = { showCategories = true },
                    onNow = { goTo(System.currentTimeMillis()) },
                    onTonight = { goTo(it) },
                    onTomorrow = { goTo(sameTimeTomorrow(System.currentTimeMillis(), TimeZone.getDefault())) },
                    onRefresh = {
                        EpgCache.noteManualRefresh()
                        onRefreshGuide()
                    },
                    modifier = Modifier.padding(horizontal = side)
                )
                when {
                    channels.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        EmptyState(
                            title = if (loading) "Finding your channels" else "No channels yet",
                            body = if (loading) "The guide fills in as soon as they load." else "Add your TV provider in Settings, Live TV."
                        )
                    }
                    rows.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        EmptyState(
                            title = if (group == GROUP_FAVORITES) "No favorites yet" else "Nothing here yet",
                            body = when {
                                group == GROUP_FAVORITES -> "Pick All channels, hold a channel name, then tap Add to favorites."
                                group in customGroups -> "None of the channels in this group are in the current list."
                                else -> "Channels you watch show up here."
                            }
                        )
                    }
                    else -> BoxWithConstraints(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            // Sideways swipes anywhere on the rows or the ruler move time. The list inside takes the up and down ones.
                            .scrollable(timeline.scroll, Orientation.Horizontal, reverseDirection = true)
                    ) {
                        val gridW = (maxWidth - side - chanW).coerceAtLeast(slotW)
                        with(LocalDensity.current) {
                            val slotPx = slotW.toPx()
                            val gridPx = gridW.toPx()
                            // Set before the rows are built, so the first ones already fit the screen.
                            remember(slotPx, gridPx, earliest, lastWindow) { timeline.fit(slotPx, gridPx, earliest, lastWindow) }
                        }
                        Column(Modifier.fillMaxSize()) {
                            TouchRuler(timeline, now, slotW, chanW, side)
                            LazyColumn(
                                Modifier.weight(1f).fillMaxWidth().nowLine(timeline, listState, now, side + chanW),
                                state = listState,
                                contentPadding = PaddingValues(start = side, bottom = 8.dp)
                            ) {
                                items(rows, key = { it.id }) { ch ->
                                    // Null while the channel's listings are read in the background.
                                    val raw = guide.scheduleForRow(ch)
                                    val cells = remember(raw) { raw?.let { list -> guideCells(list.ifEmpty { listOf(NO_INFO) }).ifEmpty { guideCells(listOf(NO_INFO)) } } }
                                    TouchRow(
                                        ch = ch,
                                        cells = cells,
                                        timeline = timeline,
                                        now = now,
                                        height = rowH,
                                        chanW = chanW,
                                        slotW = slotW,
                                        narrow = narrow,
                                        watching = ch.id == currentId,
                                        favorite = ch.id in favorites,
                                        showNumber = options.showChannelNumbers,
                                        showCatchupMark = options.showCatchupMark,
                                        onChannel = { onWatch(ch) },
                                        onChannelHold = { menuFor = ch },
                                        onProgram = { p ->
                                            // What is on now plays at once. Anything else opens its choices.
                                            if (p === NO_INFO || isOnNow(p, System.currentTimeMillis())) onWatch(ch) else picked = TouchPick(ch, p)
                                        },
                                        onProgramHold = { p -> if (p === NO_INFO) menuFor = ch else picked = TouchPick(ch, p) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // The panel and the menus sit outside the tabbed screen, so they cover the tabs too.
        BackHandler(enabled = showCategories) { showCategories = false }
        AnimatedVisibility(showCategories, enter = fadeIn(), exit = fadeOut()) { Shade { showCategories = false } }
        AnimatedVisibility(
            showCategories,
            enter = slideInHorizontally { -it } + fadeIn(),
            exit = slideOutHorizontally { -it } + fadeOut(),
            modifier = Modifier.align(Alignment.CenterStart)
        ) {
            CategoryPanel(
                title = "Show in the guide",
                items = categoryItems((customGroups.keys + groups).toList(), pinnedGroups),
                selected = group,
                countOf = { g -> groupCounts.getOrPut(g) { rowsFor(g, channels, favorites, recents, customGroups).size } },
                onPick = { g ->
                    showCategories = false
                    if (g != group) {
                        onGroupChange(g)
                        listState.requestScrollToItem(0)
                    }
                },
                onClose = { showCategories = false },
                pinned = pinnedGroups,
                onTogglePin = onTogglePin
            )
        }

        picked?.let { (ch, p) ->
            ProgramSheet(ch, p, now, onChoose = { choose(ch, it, p) }, onClose = { picked = null })
        }
        menuFor?.let { ch ->
            val favorite = ch.id in favorites
            TouchSheet(onClose = { menuFor = null }) {
                Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    ChannelLogo(ch, Modifier.size(64.dp, 36.dp))
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(ch.name, style = TvType.Section, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (options.showChannelNumbers) Text("Channel ${ch.number}", style = TvType.Caption, color = Tv.Ink3)
                    }
                }
                Spacer(Modifier.height(10.dp))
                SheetRow("Watch now", TvIcons.Play) {
                    menuFor = null
                    onWatch(ch)
                }
                SheetRow(if (favorite) "Remove from favorites" else "Add to favorites", if (favorite) TvIcons.StarFilled else TvIcons.Star) {
                    menuFor = null
                    onToggleFavorite(ch)
                    showToast(if (favorite) "Removed ${ch.name} from favorites" else "Added ${ch.name} to favorites")
                }
            }
        }
    }
}

/** The category, the jumps in time and Refresh guide. Two lines when upright and one when sideways, where height is short. */
@Composable
private fun TouchHeader(
    narrow: Boolean,
    category: String,
    now: Long,
    refreshing: Boolean,
    onCategories: () -> Unit,
    onNow: () -> Unit,
    onTonight: (Long) -> Unit,
    onTomorrow: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier
) {
    // Dimmed once 7 PM has passed.
    val tonight = tonightStart(now, TimeZone.getDefault())
    val gap = Arrangement.spacedBy(8.dp)

    @Composable
    fun Category(space: Modifier) {
        HeaderButton(onCategories, space, color = Tv.Surface2) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(category, style = TvType.BodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Icon(TvIcons.ChevronDown, contentDescription = "Choose a category", modifier = Modifier.size(20.dp))
            }
        }
    }

    @Composable
    fun Refresh() {
        HeaderButton(onRefresh, Modifier, enabled = !refreshing) { JumpText(if (refreshing) "Refreshing" else "Refresh") }
    }

    @Composable
    fun Jumps(space: Modifier, side: Dp) {
        HeaderButton(onNow, space) { JumpText("Now", side) }
        HeaderButton({ tonight?.let(onTonight) }, space, enabled = tonight != null) { JumpText("Tonight", side) }
        HeaderButton(onTomorrow, space) { JumpText("Tomorrow", side) }
    }

    if (narrow) {
        Column(modifier.fillMaxWidth(), verticalArrangement = gap) {
            Row(horizontalArrangement = gap) {
                Category(Modifier.weight(1f))
                Refresh()
            }
            Row(horizontalArrangement = gap) { Jumps(Modifier.weight(1f), 4.dp) }
        }
    } else {
        Row(modifier.fillMaxWidth(), horizontalArrangement = gap) {
            Category(Modifier.weight(1f))
            Row(horizontalArrangement = gap) { Jumps(Modifier.widthIn(min = 72.dp), 12.dp) }
            Refresh()
        }
    }
}

@Composable
private fun JumpText(text: String, side: Dp = 14.dp) =
    Text(text, style = TvType.BodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = side))

@Composable
private fun HeaderButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean = true,
    color: Color = Tv.Glass,
    content: @Composable () -> Unit
) {
    Box(
        modifier
            .heightIn(min = TouchTarget)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(RoundedCornerShape(12.dp))
            .background(color)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) { content() }
}

/**
 * Lays out [GuideTimeline.stretch] at its full width and slides it under the left edge. The slide is read
 * only while drawing, so a swipe does not lay the row out again.
 */
private fun Modifier.slideWith(timeline: GuideTimeline, stretch: GuideStretch): Modifier = this
    .clipToBounds()
    .layout { measurable, limits ->
        val width = timeToPx(stretch.to - stretch.from, timeline.slotPx).roundToInt()
        val placeable = measurable.measure(Constraints.fixed(width, limits.maxHeight))
        layout(limits.maxWidth, limits.maxHeight) {
            placeable.placeWithLayer(0, 0) {
                translationX = timeToPx(stretch.from - timeline.start, timeline.slotPx)
            }
        }
    }

/** A line down the rows at the present time, behind the cells, so it does not cross their titles. It stops at the last row. */
private fun Modifier.nowLine(timeline: GuideTimeline, rows: LazyListState, now: Long, gridLeft: Dp): Modifier = drawWithContent {
    val x = gridLeft.toPx() + timeToPx(now - timeline.start, timeline.slotPx)
    val last = rows.layoutInfo.visibleItemsInfo.lastOrNull()
    val bottom = if (last == null) 0f else (last.offset + last.size).toFloat().coerceIn(0f, size.height)
    if (x >= gridLeft.toPx() && x <= size.width) drawRect(Tv.Accent, Offset(x - 1.dp.toPx(), 0f), Size(2.dp.toPx(), bottom))
    drawContent()
}

/** The day at the left edge, then the times along the top. */
@Composable
private fun TouchRuler(timeline: GuideTimeline, now: Long, slotW: Dp, chanW: Dp, side: Dp) {
    val zone = TimeZone.getDefault()
    val day by remember(now, zone) { derivedStateOf { dayLabel(timeline.start, now, zone) } }
    Row(Modifier.fillMaxWidth().padding(start = side).height(RULER_HEIGHT), verticalAlignment = Alignment.CenterVertically) {
        Text(day, style = TvType.CaptionStrong, color = Tv.Accent, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(chanW).padding(end = 6.dp))
        val stretch = timeline.stretch
        Box(Modifier.weight(1f).fillMaxHeight().slideWith(timeline, stretch)) {
            for (k in 0 until ((stretch.to - stretch.from) / SLOT).toInt()) {
                val time = stretch.from + k * SLOT
                // The day is said again where midnight falls.
                val mark = dayMark(time, now, zone)?.takeIf { it != dayMark(time - SLOT, now, zone) }
                key(time) {
                    Row(Modifier.offset(x = slotW * k).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(1.dp).height(14.dp).background(Color(0x26FFFFFF)))
                        Spacer(Modifier.width(6.dp))
                        Text(if (mark == null) formatTime(time) else "$mark ${formatTime(time)}", style = TvType.CaptionStrong, color = Tv.Ink2, maxLines = 1)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.tapOrHold(holdLabel: String, onTap: () -> Unit, onHold: () -> Unit): Modifier {
    val haptics = LocalHapticFeedback.current
    return combinedClickable(
        onLongClickLabel = holdLabel,
        onLongClick = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onHold()
        },
        onClick = onTap
    )
}

/** One channel: its name, which stays put, and its programmes, which slide with the time. */
@Composable
private fun TouchRow(
    ch: LiveChannel,
    cells: List<GuideCell>?,
    timeline: GuideTimeline,
    now: Long,
    height: Dp,
    chanW: Dp,
    slotW: Dp,
    narrow: Boolean,
    watching: Boolean,
    favorite: Boolean,
    showNumber: Boolean,
    showCatchupMark: Boolean,
    onChannel: () -> Unit,
    onChannelHold: () -> Unit,
    onProgram: (Program) -> Unit,
    onProgramHold: (Program) -> Unit
) {
    Row(Modifier.fillMaxWidth().height(height)) {
        val nameColor = if (watching) Tv.Accent else Tv.Ink

        @Composable
        fun Number() = Text(ch.number.toString(), style = TvType.CaptionStrong, color = if (watching) Tv.Accent else Tv.Ink3, maxLines = 1)

        @Composable
        fun Star() = Icon(TvIcons.StarFilled, contentDescription = "Favorite", tint = Tv.Accent, modifier = Modifier.size(12.dp))

        Box(
            Modifier
                .width(chanW)
                .fillMaxHeight()
                .clip(RoundedCornerShape(8.dp))
                .tapOrHold("Channel menu", onChannel, onChannelHold)
                .padding(end = 6.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (narrow) {
                // The number goes above the name, so the name has the full width.
                Column {
                    val logo = !ch.logo.isNullOrBlank()
                    if (showNumber || logo || favorite) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (showNumber) Number()
                            if (logo) ChannelLogo(ch, Modifier.size(30.dp, 16.dp), compact = true)
                            if (favorite) Star()
                        }
                    }
                    Text(ch.name, style = CHANNEL_NAME, color = nameColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (showNumber) Box(Modifier.width(36.dp)) { Number() }
                    ChannelLogo(ch, Modifier.size(44.dp, 26.dp), compact = true)
                    Spacer(Modifier.width(8.dp))
                    Text(ch.name, style = CHANNEL_NAME, color = nameColor, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (favorite) Star()
                }
            }
        }
        TouchCells(cells, timeline, now, slotW, showCatchupMark && ch.catchup, onProgram, onProgramHold, Modifier.weight(1f).fillMaxHeight())
    }
}

/** A channel's programmes near the screen. Only this part of the row is built again as time moves. */
@Composable
private fun TouchCells(
    cells: List<GuideCell>?,
    timeline: GuideTimeline,
    now: Long,
    slotW: Dp,
    catchup: Boolean,
    onProgram: (Program) -> Unit,
    onProgramHold: (Program) -> Unit,
    modifier: Modifier
) {
    val stretch = timeline.stretch
    val near = remember(cells, stretch) { cells?.filter { it.end > stretch.from && it.start < stretch.to } }
    if (near == null) {
        Box(modifier)
        return
    }
    if (near.isEmpty()) {
        Box(modifier, contentAlignment = Alignment.CenterStart) {
            Text("No guide information", style = TvType.Small, color = Tv.Ink3, maxLines = 1, modifier = Modifier.padding(horizontal = 10.dp))
        }
        return
    }
    Box(modifier.slideWith(timeline, stretch)) {
        near.forEach { cell ->
            key(cell.start) {
                val from = maxOf(cell.start, stretch.from)
                val to = minOf(cell.end, stretch.to)
                TouchCell(
                    p = cell.program,
                    from = from,
                    timeline = timeline,
                    now = now,
                    left = slotW * ((from - stretch.from).toFloat() / SLOT),
                    width = slotW * ((to - from).toFloat() / SLOT),
                    catchup = catchup,
                    onTap = { onProgram(cell.program) },
                    onHold = { onProgramHold(cell.program) }
                )
            }
        }
    }
}

@Composable
private fun TouchCell(
    p: Program,
    from: Long,
    timeline: GuideTimeline,
    now: Long,
    left: Dp,
    width: Dp,
    catchup: Boolean,
    onTap: () -> Unit,
    onHold: () -> Unit
) {
    val live = p !== NO_INFO && isOnNow(p, now)
    val density = LocalDensity.current
    // Changes only for a cell that crosses the left edge, so the others are not measured again.
    val shift by remember(from, width, density, timeline) {
        val cellPx = with(density) { width.toPx() }
        val minPx = with(density) { MIN_TITLE.toPx() }
        derivedStateOf { titleShift(timeToPx(timeline.start - from, timeline.slotPx), cellPx, minPx).roundToInt() }
    }
    // Judged on the part of the cell still on screen.
    val roomy by remember(from, width, density, timeline) {
        val cellPx = with(density) { width.toPx() }
        val roomPx = with(density) { TWO_LINE_TITLE.toPx() * fontScale.coerceAtLeast(1f) }
        derivedStateOf { cellPx - shift >= roomPx }
    }
    Box(
        Modifier
            .offset(x = left)
            .width(width)
            .fillMaxHeight()
            .padding(horizontal = 1.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(if (live) ON_NOW else OFF_NOW)
            .tapOrHold("Details", onTap, onHold),
        contentAlignment = Alignment.CenterStart
    ) {
        if (width >= MIN_TITLE) Column(
            Modifier
                .layout { measurable, limits ->
                    val placeable = measurable.measure(limits.copy(minWidth = 0, maxWidth = (limits.maxWidth - shift).coerceAtLeast(0)))
                    layout(limits.maxWidth, placeable.height) { placeable.place(shift, 0) }
                }
                .padding(horizontal = 8.dp)
        ) {
            val dim = p !== NO_INFO && p.end <= now
            Text(
                p.title,
                style = CELL_TITLE,
                color = if (p === NO_INFO) Tv.Ink3 else if (dim) Tv.Ink2 else Tv.Ink,
                maxLines = if (roomy) 2 else 1,
                overflow = TextOverflow.Ellipsis
            )
            if (p !== NO_INFO) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(formatTime(p.start), style = CELL_TIME, color = Tv.Ink3, maxLines = 1)
                    // The mark is only a picture. Holding the show still offers it from the start when the mark is off.
                    if (catchup && p.start <= now) {
                        Spacer(Modifier.width(4.dp))
                        Icon(TvIcons.Replay, contentDescription = "Catch-up", tint = Tv.Ink3, modifier = Modifier.size(11.dp))
                    }
                }
            }
        }
    }
}

/** The dark area behind a panel or menu. Tapping it closes what is open. */
@Composable
private fun Shade(onClose: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x99000000))
            .clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = "Close", onClick = onClose)
    )
}

/** A menu at the bottom of the phone. Tapping outside it or going back closes it. */
@Composable
private fun TouchSheet(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    BackHandler { onClose() }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Shade(onClose)
        Column(
            Modifier
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .heightIn(max = maxHeight * 0.9f)
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(Tv.Surface2)
                // A tap on the sheet itself is not a tap outside it.
                .pointerInput(Unit) { detectTapGestures { } }
                .verticalScroll(rememberScrollState())
                .padding(top = 20.dp, bottom = 12.dp),
            content = content
        )
    }
}

@Composable
private fun SheetRow(text: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = Tv.Ink2, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(16.dp))
        Text(text, style = TvType.BodyStrong)
    }
}

/** A programme's details and what can be done with it. */
@Composable
private fun ProgramSheet(ch: LiveChannel, p: Program, now: Long, onChoose: (TouchChoice) -> Unit, onClose: () -> Unit) {
    // Read on a background thread from the guide database, which keeps the descriptions.
    val desc by produceState("", ch.id, p.start) {
        value = withContext(Dispatchers.IO) { EpgCache.descriptionFor(ch.epgId, ch.providerName, p.start) }
    }
    val live = isOnNow(p, now)
    val choices = touchChoices(guideSelection(p.start, p.end, now, false, ch.catchup))
    TouchSheet(onClose) {
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(p.title, style = TvType.Title, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (live) LivePill()
                Text(
                    listOfNotNull(ch.name, dayMark(p.start, now, TimeZone.getDefault()), formatRange(p)).joinToString(" · "),
                    style = TvType.Small,
                    color = Tv.Ink2
                )
            }
            if (live) Text(timeLeft(p, now), style = TvType.Small, color = Tv.Ink3)
            if (desc.isNotBlank()) Text(desc, style = TvType.Body, color = Tv.Ink2, maxLines = 6, overflow = TextOverflow.Ellipsis)
            if (choices.isEmpty()) Text("This show has ended and cannot be replayed.", style = TvType.Small, color = Tv.Ink3)
        }
        Spacer(Modifier.height(10.dp))
        choices.forEach { choice ->
            when (choice) {
                TouchChoice.WatchNow -> SheetRow("Watch now", TvIcons.Play) { onChoose(choice) }
                TouchChoice.FromStart -> SheetRow("Watch from the start", TvIcons.Replay) { onChoose(choice) }
                TouchChoice.Remind -> SheetRow("Remind me", TvIcons.Eye) { onChoose(choice) }
                TouchChoice.Record -> SheetRow("Record", TvIcons.Download) { onChoose(choice) }
            }
        }
        SheetRow("Close", TvIcons.ChevronDown, onClose)
    }
}
