package com.dallas.cabletv.ui.companion

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.dallas.cabletv.data.companion.client.BrowseProgram
import com.dallas.cabletv.data.companion.client.GuideChannel
import com.dallas.cabletv.data.companion.client.TitleItem
import com.dallas.cabletv.ui.Tv
import com.dallas.cabletv.ui.TvIcons
import com.dallas.cabletv.ui.TvType
import com.dallas.cabletv.ui.formatTime
import kotlinx.coroutines.delay

/** How long typing has to pause before a search goes out, and how much has to be typed. */
private const val SEARCH_PAUSE_MS = 350L
private const val SEARCH_MIN_LETTERS = 2

/** True when [query] is long enough to search for while it is being typed. */
internal fun searchable(query: String): Boolean = query.trim().length >= SEARCH_MIN_LETTERS

internal fun span(p: BrowseProgram): String = "${formatTime(p.startMs)} to ${formatTime(p.endMs)}"

/** Shown in place of a page that has nothing yet and cannot ask the TV. [what] starts the sentence, such as "The guide". */
@Composable
internal fun NeedsTheTv(what: String, reach: Reach, m: TvScreenModel) {
    val atv by m.atvState.collectAsState()
    Column(Modifier.padding(16.dp)) {
        SectionCard(null) {
            if (reach == Reach.CONNECTING) {
                Text("Connecting to the TV...", style = TvType.Body, color = Tv.Ink2)
            } else {
                Text("$what needs Cable TV open on the TV.", style = TvType.Body, color = Tv.Ink2)
                if (atv.connected) PrimaryButton("Open Cable TV", onClick = { m.openCableTv() }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

/** A thin moving line while something loads. It keeps its height, so nothing jumps when it goes. */
@Composable
internal fun LoadingLine(busy: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(2.dp)) {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = Tv.Accent, trackColor = Tv.Bg)
    }
}

/** A row in a list: a picture, a title, up to two quieter lines, and room at the end for a star. */
@Composable
internal fun ListRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String = "",
    more: String = "",
    lead: @Composable () -> Unit = {},
    end: @Composable () -> Unit = {}
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .heightIn(min = 60.dp)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        lead()
        Column(Modifier.weight(1f)) {
            Text(title, style = TvType.BodyStrong, color = Tv.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) Text(detail, style = TvType.Small, color = Tv.Ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (more.isNotEmpty()) Text(more, style = TvType.Small, color = Tv.Ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        end()
    }
}

/** A channel's logo, or the first letters of its name. */
@Composable
internal fun ChannelMark(name: String, logo: String?) {
    Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(Tv.Surface3), contentAlignment = Alignment.Center) {
        if (logo != null) {
            AsyncImage(logo, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(4.dp))
        } else {
            Text(name.take(3).trim().uppercase(), style = TvType.CaptionStrong, color = Tv.Ink2)
        }
    }
}

/** The star at the end of a channel's row. It stays tappable when the TV cannot change favorites, and the tap says why. */
@Composable
internal fun StarTap(on: Boolean, name: String, onClick: () -> Unit) {
    IconTap(
        if (on) TvIcons.StarFilled else TvIcons.Star,
        if (on) "Remove $name from favorites" else "Add $name to favorites",
        onClick,
        tint = if (on) Tv.Accent else Tv.Ink3
    )
}

/** Search across channels and movies or shows, as you type. Tapping a channel tunes the TV; tapping a title opens it there. */
@Composable
internal fun SearchTab(m: TvScreenModel, reach: Reach) {
    val results by m.searchResults.collectAsState()
    val favorites by m.favoriteIds.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    val online = reach == Reach.ONLINE
    val list = rememberLazyListState()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current

    LaunchedEffect(query, online) {
        if (!searchable(query)) {
            m.clearSearch()
        } else if (online) {
            delay(SEARCH_PAUSE_MS)
            m.search(query)
        }
    }
    LaunchedEffect(online) { if (online) m.loadFavorites() }
    // New results start at the top. The same ones, after a visit to another page, stay where they were.
    var shownFor by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(results.data) {
        if (results.data != null && shownFor != query) {
            shownFor = query
            list.scrollToItem(0)
        }
    }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            textStyle = TvType.Section,
            placeholder = { Text("A channel, show or movie", style = TvType.Section, color = Tv.Ink3) },
            leadingIcon = { Icon(TvIcons.Search, contentDescription = null, tint = Tv.Ink2, modifier = Modifier.size(22.dp)) },
            trailingIcon = if (query.isEmpty()) null else {
                { IconTap(TvIcons.Close, "Clear", onClick = { query = "" }, tint = Tv.Ink2) }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions {
                if (online && query.isNotBlank()) m.search(query)
                keyboard?.hide()
                focus.clearFocus()
            },
            shape = RoundedCornerShape(14.dp),
            colors = fieldColors()
        )
        LoadingLine(results.busy, Modifier.padding(horizontal = 16.dp))
        results.error?.let { MessageLine(it, error = true, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
        val found = results.data
        if (found == null) {
            when {
                !online -> NeedsTheTv("Search", reach, m)
                !searchable(query) -> Text("Type two letters or more.", style = TvType.Body, color = Tv.Ink3, modifier = Modifier.padding(16.dp))
            }
            return@Column
        }
        LazyColumn(Modifier.weight(1f), list, contentPadding = PaddingValues(start = 16.dp, end = 4.dp, bottom = 16.dp)) {
            if (found.channels.isNotEmpty()) {
                item(key = "channels") { ListHeading("Channels") }
                items(found.channels, key = { "channel:" + it.id }) { ch ->
                    val on = ch.id in favorites
                    ChannelRow(ch, on, onStar = { m.setFavorite(ch.id, ch.name, !on, ch.number) }) { m.watchChannel(ch.id, ch.name) }
                }
            }
            if (found.titles.isNotEmpty()) {
                item(key = "titles") { ListHeading("Movies and shows") }
                items(found.titles, key = { "title:" + it.key }) { t -> TitleRow(t) { m.openTitleOnTv(t) } }
            }
            if (found.channels.isEmpty() && found.titles.isEmpty()) {
                item(key = "none") { Text("Nothing matched.", style = TvType.Body, color = Tv.Ink2, modifier = Modifier.padding(vertical = 12.dp)) }
            }
        }
    }
}

@Composable
private fun ListHeading(text: String) {
    Text(text, style = TvType.Section, color = Tv.Ink, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
}

/** One channel, with what is on now and next. Tapping it tunes the TV. */
@Composable
private fun ChannelRow(ch: GuideChannel, favorite: Boolean, onStar: () -> Unit, onClick: () -> Unit) {
    val now = ch.now
    ListRow(
        title = if (ch.number > 0) "${ch.number} ${ch.name}" else ch.name,
        onClick = onClick,
        detail = if (now != null) "Now: ${now.title}" else "Nothing listed right now",
        more = if (ch.locked) "Locked. The TV asks for its PIN." else ch.next?.let { "Next: ${it.title} at ${formatTime(it.startMs)}" }.orEmpty(),
        end = { StarTap(favorite, ch.name, onStar) }
    )
}

private fun titleDetail(t: TitleItem): String =
    listOfNotNull(t.year?.toString(), if (t.locked) "Locked. The TV asks for its PIN." else null).joinToString(", ")

/** One movie or show, in a list. Tapping it opens it on the TV. */
@Composable
private fun TitleRow(t: TitleItem, onClick: () -> Unit) {
    ListRow(
        title = t.name,
        onClick = onClick,
        detail = titleDetail(t),
        lead = {
            Box(Modifier.size(40.dp, 60.dp).clip(RoundedCornerShape(6.dp)).background(Tv.Surface3), contentAlignment = Alignment.Center) {
                Poster(t, 18)
            }
        },
        end = { Box(Modifier.size(8.dp)) }
    )
}

/** The poster, with a plain icon behind it for a title without one, or one that will not load. */
@Composable
private fun Poster(t: TitleItem, iconSize: Int) {
    Icon(if (t.locked) TvIcons.Lock else TvIcons.Film, contentDescription = null, tint = Tv.Ink3, modifier = Modifier.size(iconSize.dp))
    if (t.image != null) AsyncImage(t.image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
}

/** The movies and shows on the TV, sorted by name. Tapping one opens it on the TV. */
@Composable
internal fun LibraryTab(m: TvScreenModel, reach: Reach) {
    val page by m.libraryPage.collectAsState()
    val movies by m.libraryMovies.collectAsState()
    val online = reach == Reach.ONLINE
    LaunchedEffect(online) {
        if (online && page.data == null && !page.busy) m.loadLibrary(movies)
    }
    if (!online && page.data == null) {
        NeedsTheTv("The library", reach, m)
        return
    }
    LibraryContent(page, movies, onKind = { m.loadLibrary(it) }, onMore = { m.loadMoreLibrary() }, onOpen = { m.openTitleOnTv(it) })
}

@Composable
internal fun LibraryContent(
    page: BrowseLoad<com.dallas.cabletv.data.companion.client.LibraryPage>,
    movies: Boolean,
    onKind: (movies: Boolean) -> Unit,
    onMore: () -> Unit,
    onOpen: (TitleItem) -> Unit
) {
    val grid = rememberLazyGridState()
    val data = page.data
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Segments(listOf("Movies", "Shows"), if (movies) 0 else 1, { if ((it == 0) != movies || page.error != null) onKind(it == 0) }, Modifier.weight(1f))
            if (data != null) Text("${data.total}", style = TvType.Small, color = Tv.Ink3)
        }
        LoadingLine(page.busy, Modifier.padding(horizontal = 16.dp))
        page.error?.let { MessageLine(it, error = true, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
        if (data == null) return@Column
        if (data.items.isEmpty()) {
            Text(if (movies) "No movies on this TV." else "No shows on this TV.", style = TvType.Body, color = Tv.Ink3, modifier = Modifier.padding(16.dp))
            return@Column
        }
        // An older TV sends no pictures, and then plain rows read better than a wall of blank posters.
        val pictures = remember(data) { data.items.any { it.image != null } }
        LaunchedEffect(data.items.size, page.error) {
            if (page.error == null && data.items.size < data.total) {
                snapshotFlow { nearEnd(grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0, data.items.size) }.collect { if (it) onMore() }
            }
        }
        LazyVerticalGrid(
            if (pictures) GridCells.Adaptive(104.dp) else GridCells.Adaptive(300.dp),
            Modifier.weight(1f),
            grid,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (pictures) 12.dp else 0.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(data.items, key = { it.key }) { t ->
                if (pictures) PosterTile(t) { onOpen(t) } else ListRow(t.name, { onOpen(t) }, detail = titleDetail(t))
            }
            if (page.error != null && data.items.size < data.total) {
                item(span = { GridItemSpan(maxLineSpan) }) { SecondaryButton("Try again", onClick = onMore, modifier = Modifier.fillMaxWidth()) }
            }
        }
    }
}

@Composable
private fun PosterTile(t: TitleItem, onClick: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp)).background(Tv.Surface2),
            contentAlignment = Alignment.Center
        ) { Poster(t, 28) }
        Text(t.name, style = TvType.SmallStrong, color = Tv.Ink, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
        Text(if (t.locked) "Locked" else t.year?.toString().orEmpty(), style = TvType.Caption, color = Tv.Ink3, maxLines = 1)
    }
}
