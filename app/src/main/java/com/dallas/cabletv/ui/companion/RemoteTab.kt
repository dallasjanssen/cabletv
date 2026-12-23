package com.dallas.cabletv.ui.companion

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import coil.compose.AsyncImage
import com.dallas.cabletv.data.companion.client.Favorite
import com.dallas.cabletv.data.companion.client.NowPlaying
import com.dallas.cabletv.data.companion.client.PairedTv
import com.dallas.cabletv.data.companion.client.RemoteKey
import com.dallas.cabletv.data.companion.client.keyAvailable
import com.dallas.cabletv.data.companion.client.nowPlaying
import com.dallas.cabletv.ui.Tv
import com.dallas.cabletv.ui.TvIcons
import com.dallas.cabletv.ui.TvType

/** Everything the remote shows. The drawing below takes this alone, so it does not depend on a connection. */
internal class RemoteView(
    val reach: Reach,
    /** True once the TV's own remote is set up for this TV, and [tvRemoteOn] while it is connected. */
    val tvRemotePaired: Boolean,
    val tvRemoteOn: Boolean,
    val poweredOn: Boolean?,
    val playing: NowPlaying,
    /** Null until they load. */
    val favorites: List<Favorite>?
) {
    fun can(key: RemoteKey): Boolean = keyAvailable(key, tvRemoteOn, reach == Reach.ONLINE)
}

/** The Remote page: what is playing, favorites, and the keys. The phone's volume buttons work the TV while it is open. */
@Composable
internal fun RemoteTab(m: TvScreenModel, tv: PairedTv, reach: Reach, allFavorites: Boolean, onAllFavorites: () -> Unit) {
    val state by m.state.collectAsState()
    val atv by m.atvState.collectAsState()
    val favorites by m.favorites.collectAsState()

    val volumeKeys = LocalVolumeKeys.current
    LifecycleResumeEffect(volumeKeys, atv.connected) {
        val mine: (RemoteKey) -> Unit = { m.press(it) }
        if (atv.connected) volumeKeys?.onKey = mine
        onPauseOrDispose { if (volumeKeys?.onKey === mine) volumeKeys.onKey = null }
    }

    fun fix(what: RemoteFix) = when (what) {
        RemoteFix.OPEN_CABLE -> m.openCableTv()
        RemoteFix.SET_UP -> m.startAtvPairing()
    }

    if (allFavorites) {
        val ids by m.favoriteIds.collectAsState()
        LaunchedEffect(m) { m.loadFavorites() }
        FavoritesPage(
            favorites = favorites.orEmpty(),
            starred = { it.id in ids },
            onStar = { f, on -> m.setFavorite(f.id, f.name, on, f.number) },
            onOpen = { m.openChannel(it) }
        )
        return
    }
    RemoteContent(
        RemoteView(reach, tv.atvPaired, atv.connected, atv.poweredOn, nowPlaying(state), favorites),
        onPress = { m.press(it) },
        onFavorite = { m.openChannel(it) },
        onAllFavorites = onAllFavorites,
        onFix = ::fix
    )
}

/** The remote's gaps and margins. */
private val GAP = 10.dp
private val EDGE = 16.dp

/**
 * The remote itself. The keys fill the height there is, so nothing scrolls on an ordinary phone. A
 * phone held sideways gets three columns: what is on, the arrows, and the other keys.
 */
@Composable
internal fun RemoteContent(
    v: RemoteView,
    onPress: (RemoteKey) -> Unit,
    onFavorite: (Favorite) -> Unit,
    onAllFavorites: () -> Unit,
    onFix: (RemoteFix) -> Unit
) {
    val hint = remoteHint(v.reach, v.tvRemotePaired, v.tvRemoteOn, v.poweredOn)
    if (v.reach == Reach.OFFLINE && !v.tvRemoteOn && hint != null) {
        NothingWorks(hint, onFix)
        return
    }
    var numbers by rememberSaveable { mutableStateOf(false) }

    @Composable
    fun Top() {
        if (hint != null) HintLine(hint, onFix) else NowPlayingRow(v.playing)
        FavoritesRow(v.favorites, onFavorite, onAllFavorites)
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth > maxHeight) {
            val key = ((maxHeight - 20.dp - GAP * 4) / 5).coerceIn(46.dp, 64.dp)
            Row(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = EDGE, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Column(Modifier.weight(1.1f), verticalArrangement = Arrangement.spacedBy(GAP)) {
                    Top()
                    PowerKeys(v, onPress, onFix, key, twoRows = true)
                }
                Box(Modifier.width(key * 5 + GAP * 4)) {
                    ArrowsOrNumbers(numbers, v, onPress, key * 5 + GAP * 4)
                }
                Column(Modifier.weight(0.8f), verticalArrangement = Arrangement.spacedBy(GAP)) {
                    KeyRow { MenuKey(MenuKeys.BACK, v, onPress, key); MenuKey(if (v.tvRemoteOn) MenuKeys.HOME else MenuKeys.INFO, v, onPress, key) }
                    KeyRow { MenuKey(MenuKeys.GUIDE, v, onPress, key); MenuKey(MenuKeys.LAST, v, onPress, key) }
                    KeyRow { ChannelKey(false, v, onPress, key); ChannelKey(true, v, onPress, key) }
                    KeyRow { if (v.tvRemoteOn) MenuKey(MenuKeys.INFO, v, onPress, key); PlayKey(v, onPress, key) }
                    KeyRow { NumbersKey(numbers, key) { numbers = !numbers } }
                }
            }
        } else {
            // What everything but the arrows takes. The arrows get the rest.
            val others = 20.dp + ROW_H * 3 + TOP_H + FAVORITE_H + GAP * 5
            val pad = (maxHeight - others).coerceIn(176.dp, 296.dp)
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = EDGE, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(GAP),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Top()
                PowerKeys(v, onPress, onFix, ROW_H, twoRows = false)
                ArrowsOrNumbers(numbers, v, onPress, pad)
                KeyRow {
                    for (k in MenuKeys.entries) if (k != MenuKeys.HOME || v.tvRemoteOn) MenuKey(k, v, onPress, ROW_H)
                }
                KeyRow {
                    ChannelKey(false, v, onPress, ROW_H)
                    ChannelKey(true, v, onPress, ROW_H)
                    PlayKey(v, onPress, ROW_H)
                    NumbersKey(numbers, ROW_H) { numbers = !numbers }
                }
            }
        }
    }
}

private val ROW_H = 54.dp
private val TOP_H = 56.dp
private val FAVORITE_H = 60.dp

@Composable
private fun KeyRow(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GAP), content = content)
}

private enum class MenuKeys(val key: RemoteKey, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    BACK(RemoteKey.BACK, "Back", TvIcons.Back),
    HOME(RemoteKey.HOME, "Home", TvIcons.Home),
    GUIDE(RemoteKey.GUIDE, "Guide", TvIcons.Guide),
    INFO(RemoteKey.INFO, "Info", TvIcons.Info),
    LAST(RemoteKey.LAST, "Last", TvIcons.Replay)
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.MenuKey(k: MenuKeys, v: RemoteView, onPress: (RemoteKey) -> Unit, height: Dp) {
    KeyIcon(
        k.icon,
        if (k == MenuKeys.LAST) "Last channel" else k.label,
        { onPress(k.key) },
        Modifier.weight(1f),
        enabled = v.can(k.key),
        height = height,
        label = k.label
    )
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.ChannelKey(up: Boolean, v: RemoteView, onPress: (RemoteKey) -> Unit, height: Dp) {
    val key = if (up) RemoteKey.CHANNEL_UP else RemoteKey.CHANNEL_DOWN
    KeyIcon(
        TvIcons.ChevronDown,
        if (up) "Channel up" else "Channel down",
        { onPress(key) },
        Modifier.weight(1f),
        enabled = v.can(key),
        height = height,
        label = if (up) "Ch up" else "Ch down",
        repeats = true,
        turn = if (up) 180f else 0f
    )
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.PlayKey(v: RemoteView, onPress: (RemoteKey) -> Unit, height: Dp) {
    KeyIcon(TvIcons.PlayPause, "Play or pause", { onPress(RemoteKey.PLAY_PAUSE) }, Modifier.weight(1f), enabled = v.can(RemoteKey.PLAY_PAUSE), height = height)
}

/** Swaps the arrows for the number keys and back. */
@Composable
private fun androidx.compose.foundation.layout.RowScope.NumbersKey(numbers: Boolean, height: Dp, onClick: () -> Unit) {
    KeyLabel(if (numbers) "Arrows" else "123", onClick, Modifier.weight(1f), description = if (numbers) "Show the arrows" else "Show the numbers", height = height)
}

/**
 * Power, volume and mute, which only the TV's own remote can press. Until it is set up its place holds
 * the way to do that, and while it connects a line that says so, so nothing below it moves.
 */
@Composable
private fun PowerKeys(v: RemoteView, onPress: (RemoteKey) -> Unit, onFix: (RemoteFix) -> Unit, height: Dp, twoRows: Boolean) {
    if (!v.tvRemoteOn) {
        if (v.tvRemotePaired) {
            LineBox(height) { Text("Connecting to power and volume...", style = TvType.Body, color = Tv.Ink2, modifier = Modifier.weight(1f)) }
        } else {
            LineBox(height) {
                Text("Power, volume and Home", style = TvType.Body, color = Tv.Ink2, modifier = Modifier.weight(1f), maxLines = 2)
                QuietButton(RemoteFix.SET_UP.label, onClick = { onFix(RemoteFix.SET_UP) }, modifier = Modifier.heightIn(min = 48.dp))
            }
        }
        return
    }

    @Composable
    fun androidx.compose.foundation.layout.RowScope.Key(icon: androidx.compose.ui.graphics.vector.ImageVector, name: String, key: RemoteKey, repeats: Boolean = false) {
        KeyIcon(icon, name, { onPress(key) }, Modifier.weight(1f), enabled = v.can(key), height = height, repeats = repeats)
    }
    if (twoRows) {
        KeyRow { Key(TvIcons.Power, "Power", RemoteKey.POWER); Key(TvIcons.VolumeOff, "Mute", RemoteKey.MUTE) }
        KeyRow {
            Key(TvIcons.VolumeDown, "Volume down", RemoteKey.VOLUME_DOWN, repeats = true)
            Key(TvIcons.VolumeUp, "Volume up", RemoteKey.VOLUME_UP, repeats = true)
        }
    } else {
        KeyRow {
            Key(TvIcons.Power, "Power", RemoteKey.POWER)
            Key(TvIcons.VolumeOff, "Mute", RemoteKey.MUTE)
            Key(TvIcons.VolumeDown, "Volume down", RemoteKey.VOLUME_DOWN, repeats = true)
            Key(TvIcons.VolumeUp, "Volume up", RemoteKey.VOLUME_UP, repeats = true)
        }
    }
}

/** A rounded strip the height of a row of keys, for a line of text and perhaps a button. */
@Composable
private fun LineBox(height: Dp, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = height)
            .clip(RoundedCornerShape(14.dp))
            .background(Tv.Surface)
            .padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

@Composable
private fun HintLine(hint: RemoteHint, onFix: (RemoteFix) -> Unit) {
    LineBox(TOP_H) {
        Text(hint.text, style = TvType.Body, color = Tv.Ink, modifier = Modifier.weight(1f), maxLines = 2)
        hint.fix?.let { fix -> QuietButton(fix.label, onClick = { onFix(fix) }, modifier = Modifier.heightIn(min = 48.dp)) }
    }
}

/** Shown in place of the keys while none of them could do anything. */
@Composable
private fun NothingWorks(hint: RemoteHint, onFix: (RemoteFix) -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(TvIcons.Tv, contentDescription = null, tint = Tv.Ink3, modifier = Modifier.size(48.dp))
        Text(hint.text, style = TvType.Section, color = Tv.Ink, textAlign = TextAlign.Center)
        Text("This connects by itself once the TV answers.", style = TvType.Body, color = Tv.Ink3, textAlign = TextAlign.Center)
        hint.fix?.let { fix -> PrimaryButton(if (fix == RemoteFix.SET_UP) "Set up power and volume" else fix.label, onClick = { onFix(fix) }) }
    }
}

/** The arrows and OK, or the number keys in the same place. [height] is the height of the whole block. */
@Composable
private fun ArrowsOrNumbers(numbers: Boolean, v: RemoteView, onPress: (RemoteKey) -> Unit, height: Dp) {
    Column(
        Modifier.widthIn(max = 344.dp).fillMaxWidth().height(height),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (numbers) {
            val key = (height - 8.dp * 3) / 4

            @Composable
            fun androidx.compose.foundation.layout.RowScope.Digit(d: Int) =
                KeyLabel(d.toString(), { onPress(RemoteKey.digit(d)) }, Modifier.weight(1f), enabled = v.can(RemoteKey.digit(d)), height = key)
            for (first in listOf(1, 4, 7)) KeyRow { for (d in first..first + 2) Digit(d) }
            KeyRow {
                Spacer(Modifier.weight(1f))
                Digit(0)
                KeyLabel("OK", { onPress(RemoteKey.OK) }, Modifier.weight(1f), enabled = v.can(RemoteKey.OK), height = key, accent = true)
            }
        } else {
            val key = (height - 8.dp * 2) / 3

            @Composable
            fun androidx.compose.foundation.layout.RowScope.Arrow(k: RemoteKey, turn: Float, name: String) =
                KeyIcon(TvIcons.ChevronRight, name, { onPress(k) }, Modifier.weight(1f), enabled = v.can(k), height = key, repeats = true, turn = turn)
            KeyRow { Spacer(Modifier.weight(1f)); Arrow(RemoteKey.UP, 270f, "Up"); Spacer(Modifier.weight(1f)) }
            KeyRow {
                Arrow(RemoteKey.LEFT, 180f, "Left")
                KeyLabel("OK", { onPress(RemoteKey.OK) }, Modifier.weight(1f), enabled = v.can(RemoteKey.OK), height = key, accent = true)
                Arrow(RemoteKey.RIGHT, 0f, "Right")
            }
            KeyRow { Spacer(Modifier.weight(1f)); Arrow(RemoteKey.DOWN, 90f, "Down"); Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun NowPlayingRow(np: NowPlaying) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = TOP_H),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)).background(Tv.Surface3), contentAlignment = Alignment.Center) {
            if (np.image != null) {
                AsyncImage(np.image, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(4.dp))
            } else {
                Icon(TvIcons.Tv, contentDescription = null, tint = Tv.Ink3, modifier = Modifier.size(24.dp))
            }
        }
        Column(Modifier.weight(1f)) {
            Text(np.title, style = TvType.Title, color = Tv.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val detail = listOfNotNull(if (np.paused) "Paused" else null, np.detail).joinToString(", ")
            if (detail.isNotEmpty()) {
                Text(detail, style = TvType.Small, color = if (np.paused) Tv.Accent else Tv.Ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** The favorite channels in a row that scrolls sideways, with See all fixed at its end. */
@Composable
private fun FavoritesRow(favorites: List<Favorite>?, onOpen: (Favorite) -> Unit, onAll: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(FAVORITE_H), verticalAlignment = Alignment.CenterVertically) {
        if (favorites.isNullOrEmpty()) {
            Text(
                if (favorites == null) "Loading favorites..." else "No favorites yet. Tap the star beside a channel in Search.",
                style = TvType.Body,
                color = Tv.Ink3
            )
            return@Row
        }
        LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(favorites, key = { it.id }) { f -> FavoriteTile(f) { onOpen(f) } }
        }
        QuietButton("See all", onClick = onAll, modifier = Modifier.heightIn(min = 48.dp))
    }
}

@Composable
private fun FavoriteTile(f: Favorite, onClick: () -> Unit) {
    val tap = rememberTap()
    Box(
        Modifier
            .size(84.dp, FAVORITE_H)
            .clip(RoundedCornerShape(12.dp))
            .background(Tv.Surface2)
            .clickable { tap(); onClick() }
            .semantics { contentDescription = f.name }
            .padding(6.dp),
        contentAlignment = Alignment.Center
    ) {
        if (f.logo != null) {
            AsyncImage(f.logo, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        } else {
            Text(f.name, style = TvType.CaptionStrong, color = Tv.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
    }
}

/** Every favorite, with a star to take one off the list. */
@Composable
internal fun FavoritesPage(
    favorites: List<Favorite>,
    starred: (Favorite) -> Boolean,
    onStar: (Favorite, Boolean) -> Unit,
    onOpen: (Favorite) -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        if (favorites.isEmpty()) {
            Text("No favorites yet. Tap the star beside a channel in Search.", style = TvType.Body, color = Tv.Ink3, modifier = Modifier.padding(EDGE))
        }
        LazyColumn(contentPadding = PaddingValues(start = EDGE, end = 4.dp, bottom = EDGE)) {
            items(favorites, key = { it.id }) { f ->
                val on = starred(f)
                ListRow(
                    title = f.name,
                    onClick = { onOpen(f) },
                    lead = { ChannelMark(f.name, f.logo) },
                    // The list holds every profile's favorites. The star is the one in use on the TV.
                    detail = listOfNotNull(
                        if (f.number > 0) "Channel ${f.number}" else null,
                        if (!on) "in another profile" else null
                    ).joinToString(", "),
                    end = { StarTap(on, f.name) { onStar(f, !on) } }
                )
            }
        }
    }
}
