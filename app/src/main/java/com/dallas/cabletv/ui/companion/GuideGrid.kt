package com.dallas.cabletv.ui.companion

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.dallas.cabletv.data.companion.client.BrowseProgram
import com.dallas.cabletv.data.companion.client.GridChannel
import com.dallas.cabletv.data.companion.client.GridPage
import com.dallas.cabletv.ui.GROUP_ALL
import com.dallas.cabletv.ui.Tv
import com.dallas.cabletv.ui.TvIcons
import com.dallas.cabletv.ui.TvType
import com.dallas.cabletv.ui.dayMark
import com.dallas.cabletv.ui.formatTime
import com.dallas.cabletv.ui.localSlotStart
import com.dallas.cabletv.ui.sameTimeTomorrow
import com.dallas.cabletv.ui.tonightStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.TimeZone

private val SLOT_W = 96.dp
private val CHANNEL_W = 116.dp
private val ROW_H = 60.dp

/** The half hour [time] falls in, on this phone's clock. */
private fun slotStart(time: Long): Long = localSlotStart(time, TimeZone.getDefault().getOffset(time).toLong())

/**
 * The guide, as the TV draws it: categories across the top, channels down the side, half hours across,
 * and a line for now. Scrolling to the right or down loads more on its own. Browsing never changes what
 * the TV shows; only tapping a channel's name, or Watch in a programme's details, does.
 */
@Composable
internal fun GuideTab(m: TvScreenModel, reach: Reach) {
    val grid by m.grid.collectAsState()
    val wanted by m.gridGroup.collectAsState()
    val favorites by m.favoriteIds.collectAsState()
    val online = reach == Reach.ONLINE
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(30_000)
        }
    }

    LaunchedEffect(online) {
        if (!online) return@LaunchedEffect
        m.loadFavorites()
        val shown = m.grid.value
        // A guide left open until everything in it has ended starts again from now.
        if (!shown.busy && (shown.data == null || shown.data.endMs <= System.currentTimeMillis())) {
            m.loadGrid(shown.data?.group ?: GROUP_ALL, slotStart(System.currentTimeMillis()))
        }
    }
    if (!online && grid.data == null) {
        NeedsTheTv("The guide", reach, m)
        return
    }
    GuideContent(
        grid = grid,
        group = wanted ?: grid.data?.group ?: GROUP_ALL,
        now = now,
        favorites = favorites,
        onShow = { group, start -> m.loadGrid(group, start) },
        onMoreChannels = { m.loadMoreGrid() },
        onLater = { m.loadLaterGrid() },
        onWatch = { m.watchChannel(it.id, it.name) },
        onFavorite = { ch, on -> m.setFavorite(ch.id, ch.name, on, ch.number) }
    )
}

@Composable
internal fun GuideContent(
    grid: BrowseLoad<GridPage>,
    group: String,
    now: Long,
    favorites: Set<String>,
    onShow: (group: String, startMs: Long) -> Unit,
    onMoreChannels: () -> Unit,
    onLater: () -> Unit,
    onWatch: (GridChannel) -> Unit,
    onFavorite: (GridChannel, Boolean) -> Unit
) {
    val page = grid.data
    // One place across for the time ruler and every row, so they move together.
    val across = rememberScrollState()
    val rows = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var picked by remember { mutableStateOf<Pair<GridChannel, BrowseProgram>?>(null) }
    val zone = TimeZone.getDefault()
    val thisSlot = slotStart(now)

    // Another category starts at the top, and another time at the left. Coming back to this page does neither.
    var topOf by rememberSaveable { mutableStateOf("") }
    var leftOf by rememberSaveable { mutableStateOf(0L) }
    LaunchedEffect(page?.group, page?.startMs) {
        if (page == null) return@LaunchedEffect
        if (topOf.isNotEmpty() && topOf != page.group) rows.scrollToItem(0)
        if (leftOf != 0L && leftOf != page.startMs) across.scrollTo(0)
        topOf = page.group
        leftOf = page.startMs
    }

    Column(Modifier.fillMaxSize()) {
        GuideChoices(
            groups = page?.groups ?: listOf(group),
            group = group,
            tonight = tonightStart(now, zone) != null,
            onNow = { if (page != null && page.startMs == thisSlot) scope.launch { across.animateScrollTo(0) } else onShow(group, thisSlot) },
            onTonight = { tonightStart(now, zone)?.let { onShow(group, slotStart(it)) } },
            onTomorrow = { onShow(group, slotStart(sameTimeTomorrow(now, zone))) },
            onGroup = { if (it != group || page == null) onShow(it, page?.startMs ?: thisSlot) }
        )
        LoadingLine(grid.busy)
        grid.error?.let { error ->
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                MessageLine(error, error = true, modifier = Modifier.weight(1f))
                QuietButton("Try again", onClick = { onShow(group, page?.startMs ?: thisSlot) })
            }
        }
        if (page == null) return@Column
        if (page.channels.isEmpty()) {
            Text("No channels in this category.", style = TvType.Body, color = Tv.Ink3, modifier = Modifier.padding(16.dp))
            return@Column
        }

        BoxWithConstraints(Modifier.weight(1f)) {
            val gridW = SLOT_W * ((page.endMs - page.startMs) / SLOT_MS).toInt().coerceAtLeast(1)
            val slotPx = with(LocalDensity.current) { SLOT_W.toPx() }
            val viewportPx = with(LocalDensity.current) { (maxWidth - CHANNEL_W).roundToPx() }
            val drawn by remember(slotPx, viewportPx) { derivedStateOf { drawnSpan(across.value, viewportPx, slotPx) } }
            val nowX: Dp? = if (now in page.startMs until page.endMs) SLOT_W * ((now - page.startMs).toFloat() / SLOT_MS) else null

            LaunchedEffect(page.endMs, page.channels.size, grid.error) {
                if (grid.error != null) return@LaunchedEffect
                val gridPx = slotPx * ((page.endMs - page.startMs) / SLOT_MS)
                snapshotFlow {
                    // Half a screen before the end, so the next hours are usually there in time.
                    val rightEdge = across.value + viewportPx * 1.5f >= gridPx
                    val bottom = nearEnd(rows.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0, page.channels.size)
                    rightEdge to bottom
                }.collect { (rightEdge, bottom) ->
                    if (bottom && page.channels.size < page.total) onMoreChannels() else if (rightEdge && canShowLater(page)) onLater()
                }
            }

            Column {
                Row(Modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(CHANNEL_W))
                    Box(Modifier.weight(1f).horizontalScroll(across)) {
                        Box(Modifier.width(gridW)) { TimeRuler(page.startMs, page.endMs, now, zone, drawn) }
                    }
                }
                LazyColumn(Modifier.weight(1f), rows, contentPadding = PaddingValues(bottom = 16.dp)) {
                    items(page.channels, key = { it.id }) { ch ->
                        Row(Modifier.fillMaxWidth().height(ROW_H)) {
                            ChannelName(ch, ch.id in favorites, onWatch = { onWatch(ch) }, onHold = { onFavorite(ch, ch.id !in favorites) })
                            Box(Modifier.weight(1f).fillMaxHeight().horizontalScroll(across)) {
                                Box(Modifier.width(gridW).fillMaxHeight()) {
                                    ChannelCells(ch, page.startMs, page.endMs, now, nowX, drawn, across) { picked = ch to it }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    picked?.let { (ch, p) ->
        ProgramDialog(
            ch,
            p,
            onNow = now >= p.startMs && now < p.endMs,
            favorite = ch.id in favorites,
            onFavorite = { onFavorite(ch, it) },
            onWatch = {
                onWatch(ch)
                picked = null
            },
            onClose = { picked = null }
        )
    }
}

/** The times to jump to and the categories: two rows on an upright phone, one where there is width for it. */
@Composable
private fun GuideChoices(
    groups: List<String>,
    group: String,
    tonight: Boolean,
    onNow: () -> Unit,
    onTonight: () -> Unit,
    onTomorrow: () -> Unit,
    onGroup: (String) -> Unit
) {
    val row = rememberLazyListState()
    // Shows the chosen category when it is out of view, such as the first time the list arrives.
    LaunchedEffect(groups, group) {
        val at = groups.indexOf(group)
        if (at >= 0 && row.layoutInfo.visibleItemsInfo.none { it.index == at && it.offset + it.size <= row.layoutInfo.viewportEndOffset }) {
            row.scrollToItem(at)
        }
    }

    @Composable
    fun Times(modifier: Modifier) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GuideChip("Now", false, onNow)
            if (tonight) GuideChip("Tonight", false, onTonight)
            GuideChip("Tomorrow", false, onTomorrow)
        }
    }

    @Composable
    fun Categories(modifier: Modifier) {
        LazyRow(modifier, row, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(groups) { name -> GuideChip(name, name == group) { onGroup(name) } }
        }
    }

    BoxWithConstraints {
        if (maxWidth > 600.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Times(Modifier.padding(start = 16.dp, end = 12.dp))
                Box(Modifier.size(1.dp, 24.dp).background(Tv.Surface3))
                Categories(Modifier.weight(1f))
            }
        } else {
            Column {
                Categories(Modifier.fillMaxWidth())
                Times(Modifier.padding(horizontal = 16.dp))
            }
        }
    }
}

/** A choice at the top of the guide, with a full size target around a smaller shape. */
@Composable
private fun GuideChip(name: String, chosen: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .height(48.dp)
            .selectable(selected = chosen, role = Role.Tab, onClick = onClick)
            .padding(vertical = 5.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (chosen) Tv.Accent else Tv.Surface2)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(name, style = TvType.SmallStrong, color = if (chosen) Tv.FocusInk else Tv.Ink, maxLines = 1)
    }
}

/** The half hours above the grid. Every two hours, times on another day say which. */
@Composable
private fun TimeRuler(startMs: Long, endMs: Long, now: Long, zone: TimeZone, drawn: LongRange) {
    val slots = ((endMs - startMs) / SLOT_MS).toInt()
    for (i in 0 until slots) {
        val at = i * SLOT_MS
        if (at + SLOT_MS <= drawn.first || at >= drawn.last) continue
        val time = startMs + at
        val day = dayMark(time, now, zone)
        Text(
            if (day != null && i % 4 == 0) "$day ${formatTime(time)}" else formatTime(time),
            style = TvType.CaptionStrong,
            color = Tv.Ink3,
            maxLines = 1,
            modifier = Modifier.offset(x = SLOT_W * i).padding(start = 6.dp)
        )
    }
}

/** The channel at the start of a row. Tapping it tunes the TV, and holding it adds or removes the favorite. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChannelName(ch: GridChannel, favorite: Boolean, onWatch: () -> Unit, onHold: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    Column(
        Modifier
            .width(CHANNEL_W)
            .fillMaxHeight()
            .combinedClickable(
                onClickLabel = "watch on the TV",
                onLongClickLabel = if (favorite) "remove from favorites" else "add to favorites",
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onHold()
                },
                onClick = onWatch
            )
            .padding(start = 16.dp, end = 6.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(ch.name, style = TvType.SmallStrong, color = Tv.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (ch.number > 0) Text(ch.number.toString(), style = TvType.Caption, color = Tv.Ink3)
            if (favorite) Icon(TvIcons.StarFilled, contentDescription = "Favorite", tint = Tv.Accent, modifier = Modifier.size(12.dp))
            if (ch.locked) Icon(TvIcons.Lock, contentDescription = "Locked", tint = Tv.Ink3, modifier = Modifier.size(12.dp))
        }
    }
}

/**
 * One channel's programmes, each as a block from its start to its end, and the line for now. Only the
 * blocks inside [drawn] are made, so a long guide costs no more to scroll than a short one. A channel the
 * guide has nothing for gets one blank block, as on the TV.
 */
@Composable
private fun ChannelCells(
    ch: GridChannel,
    windowStart: Long,
    windowEnd: Long,
    now: Long,
    nowX: Dp?,
    drawn: LongRange,
    across: ScrollState,
    onPick: (BrowseProgram) -> Unit
) {
    val cells = ch.programs.ifEmpty { listOf(BrowseProgram("No guide information", windowStart, windowEnd, "", false)) }
    cells.forEach { p ->
        val from = maxOf(p.startMs, windowStart) - windowStart
        val to = minOf(p.endMs, windowEnd) - windowStart
        if (to <= from || to <= drawn.first || from >= drawn.last) return@forEach
        val left = SLOT_W * (from.toFloat() / SLOT_MS)
        val width = SLOT_W * ((to - from).toFloat() / SLOT_MS)
        val onNow = ch.programs.isNotEmpty() && now >= p.startMs && now < p.endMs
        Box(
            Modifier
                .offset(x = left)
                .width(width)
                .fillMaxHeight()
                .padding(vertical = 3.dp, horizontal = 1.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(if (onNow) Tv.Accent.copy(alpha = 0.22f) else Tv.Surface2)
                .clickable(enabled = ch.programs.isNotEmpty()) { onPick(p) }
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(
                p.title,
                style = TvType.Small,
                color = if (onNow) Tv.Ink else Tv.Ink2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                // The title stays in view while its programme runs in from the left.
                modifier = Modifier.offset {
                    val most = (width - 48.dp).roundToPx().coerceAtLeast(0)
                    IntOffset((across.value - left.roundToPx()).coerceIn(0, most), 0)
                }
            )
        }
    }
    if (nowX != null) Box(Modifier.offset(x = nowX).width(2.dp).fillMaxHeight().background(Tv.Accent))
}

/** A programme's details, with Watch while it is on, and the channel's star. */
@Composable
private fun ProgramDialog(
    ch: GridChannel,
    p: BrowseProgram,
    onNow: Boolean,
    favorite: Boolean,
    onFavorite: (Boolean) -> Unit,
    onWatch: () -> Unit,
    onClose: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = Tv.Surface2,
        titleContentColor = Tv.Ink,
        textContentColor = Tv.Ink2,
        title = { Text(p.title, style = TvType.Title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(ch.name, style = TvType.BodyStrong, color = Tv.Ink)
                        Text(span(p), style = TvType.Body, color = Tv.Ink2)
                    }
                    StarTap(favorite, ch.name) { onFavorite(!favorite) }
                }
                if (p.desc.isNotBlank()) Text(p.desc, style = TvType.Body, color = Tv.Ink2)
                if (onNow && ch.locked) Text("Locked. The TV asks for its PIN.", style = TvType.Small, color = Tv.Ink3)
            }
        },
        confirmButton = { if (onNow) QuietButton("Watch on the TV", onClick = onWatch) else QuietButton("Close", onClick = onClose) },
        dismissButton = if (onNow) ({ QuietButton("Close", onClick = onClose) }) else null
    )
}
