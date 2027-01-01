package com.dallas.cabletv.ui

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import coil.compose.AsyncImage
import com.dallas.cabletv.data.cleanDisplayName
import com.dallas.cabletv.data.HA_PAUSED
import com.dallas.cabletv.data.HA_PLAYING
import com.dallas.cabletv.data.HomeAssistantReporter
import com.dallas.cabletv.data.JellyfinClient
import com.dallas.cabletv.data.PlaybackSegment
import com.dallas.cabletv.data.Chapter
import com.dallas.cabletv.data.Convert
import com.dallas.cabletv.data.DisplaySync
import com.dallas.cabletv.data.PlayerOptionsStore
import com.dallas.cabletv.data.SegmentAction
import com.dallas.cabletv.data.SegmentKind
import com.dallas.cabletv.data.TitlePlan
import com.dallas.cabletv.data.TitleRequest
import com.dallas.cabletv.data.TitleTrack
import com.dallas.cabletv.data.deviceSupport
import com.dallas.cabletv.data.SubtitleLook
import com.dallas.cabletv.data.SubtitleStyle
import com.dallas.cabletv.data.TrickplayPreviews
import com.dallas.cabletv.data.VodPrefs
import com.dallas.cabletv.data.activeSegment
import com.dallas.cabletv.data.Settings
import com.dallas.cabletv.data.UserStateStore
import com.dallas.cabletv.data.VodItem
import com.dallas.cabletv.data.XtreamClient
import com.dallas.cabletv.data.TitleFailure
import com.dallas.cabletv.data.TrackMemory
import com.dallas.cabletv.data.titleFailure
import com.dallas.cabletv.data.newPlayer
import com.dallas.cabletv.data.vodNowPlaying
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Everything the movie and show rows need, loaded once by the app and shared with Home. */
data class VodShelves(
    val continueWatching: List<VodItem> = emptyList(),
    /** The next unwatched episode of each show the viewer follows. */
    val nextUp: List<VodItem> = emptyList(),
    val recent: List<VodItem> = emptyList(),
    val movies: List<VodItem> = emptyList(),
    val series: List<VodItem> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null
) {
    val isEmpty: Boolean get() = continueWatching.isEmpty() && nextUp.isEmpty() && recent.isEmpty() && movies.isEmpty() && series.isEmpty()
}

private fun keyOf(item: VodItem) = "${item.source}:${item.id}"

/** Past this much of an episode, it counts as watched. The provider sends no watched flag of its own. */
private const val WATCHED_FRACTION = 0.9f

/** One row of the library. [key] is unique even when two rows share a label. */
private class LibraryRow(val key: String, val title: String, val items: List<VodItem>)

/** The card to focus when the library comes back: its row, its key, and where it sat in the row. */
private data class LibraryFocus(val rowKey: String, val itemKey: String, val index: Int)

private fun libraryRows(shelves: VodShelves): List<LibraryRow> {
    fun grouped(title: String, items: List<VodItem>): List<Pair<String, List<VodItem>>> {
        if (items.isEmpty()) return emptyList()
        // Categories that differ only in case or spacing share one row.
        val groups = items.groupBy { cleanDisplayName(it.category).ifBlank { title }.lowercase() }
        if (groups.size <= 1) return listOf(title to items)
        return groups.values.map { list ->
            val name = cleanDisplayName(list.first().category).ifBlank { title }
            (if (name.equals(title, true)) title else "$title · $name") to list
        }
    }
    val labelled = listOfNotNull(
        shelves.continueWatching.takeIf { it.isNotEmpty() }?.let { "Continue watching" to it },
        shelves.nextUp.takeIf { it.isNotEmpty() }?.let { "Next up" to it },
        shelves.recent.takeIf { it.isNotEmpty() }?.let { "Recently added" to it }
    ) + grouped("Movies", shelves.movies) + grouped("Shows", shelves.series)
    // List keys must be unique, so a label seen before gets a number. Cards in a row are unique too.
    val used = HashSet<String>()
    return labelled.map { (label, list) ->
        var key = label
        var n = 1
        while (!used.add(key)) {
            n++
            key = "$label ($n)"
        }
        LibraryRow(key, label, list.distinctBy { keyOf(it) })
    }
}

/** Row and card index for [focus], or the first card when it is gone. Null when there are no rows. */
private fun focusTarget(rows: List<LibraryRow>, focus: LibraryFocus?): Pair<Int, Int>? {
    if (rows.isEmpty()) return null
    if (focus == null) return 0 to 0
    val r = rows.indexOfFirst { it.key == focus.rowKey }
    if (r < 0) return 0 to 0
    val list = rows[r].items
    val i = list.indexOfFirst { keyOf(it) == focus.itemKey }
    return r to (if (i >= 0) i else focus.index.coerceIn(0, list.lastIndex))
}

/**
 * Movies and shows from Jellyfin and the TV provider. Picking a title opens its details page,
 * which plays, resumes, or lists the episodes. Back steps out one level at a time.
 * [requireUnlock] runs before any title opens or plays: it calls the action when the parental
 * lock allows it, asking for the PIN first when needed.
 */
@Composable
fun OnDemandScreen(
    nav: NavActions,
    settings: Settings,
    shelves: VodShelves,
    userState: UserStateStore,
    pendingVod: VodItem?,
    onPendingConsumed: () -> Unit,
    onPlaybackEnded: () -> Unit,
    onWatchedChanged: () -> Unit = {},
    onLeaveDetail: () -> Unit,
    jellyfinToken: String = "",
    jellyfinUserId: String = "",
    requireUnlock: (VodItem, () -> Unit) -> Unit = { _, go -> go() },
    cast: CastController? = null
) {
    val token = jellyfinToken.ifBlank { settings.jellyfinToken }
    val userId = jellyfinUserId.ifBlank { settings.jellyfinUserId }
    val jellyfin = remember(settings.jellyfinServer, token, userId) {
        if (settings.jellyfinServer.isNotBlank() && token.isNotBlank() && userId.isNotBlank()) {
            JellyfinClient(settings.jellyfinServer, token, userId)
        } else {
            null
        }
    }
    val xtream = remember(settings) {
        if (settings.hasXtream) XtreamClient(settings.xtreamServer, settings.xtreamUser, settings.xtreamPass) else null
    }

    var detail by remember { mutableStateOf<VodItem?>(null) }
    var openedFromElsewhere by remember { mutableStateOf(false) }
    var episodes by remember { mutableStateOf<List<VodItem>?>(null) }
    // The show [episodes] belongs to, as source:id.
    var episodesFor by remember { mutableStateOf<String?>(null) }
    var playing by remember { mutableStateOf<VodItem?>(null) }
    var startOver by remember { mutableStateOf(false) }
    var lastPlayedId by remember { mutableStateOf<String?>(null) }
    var resumeTick by remember { mutableIntStateOf(0) }

    // Kept out here, not inside the library or the details page, so coming back from a page or
    // from playback finds the same scroll positions, the same card and the same season.
    var libraryFocus by remember { mutableStateOf<LibraryFocus?>(null) }
    val libraryList = rememberLazyListState()
    val rowStates = remember { mutableMapOf<String, LazyListState>() }
    var detailSeason by remember { mutableStateOf<Int?>(null) }
    val episodeList = remember(detail?.source, detail?.id) { LazyListState() }

    suspend fun loadEpisodes(source: String, seriesId: String): List<VodItem> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (source == "xtream") xtream?.seriesEpisodes(seriesId).orEmpty() else jellyfin?.episodes(seriesId).orEmpty()
            }.getOrDefault(emptyList())
        }.distinctBy { it.id }

    fun play(item: VodItem, fromStart: Boolean) {
        requireUnlock(item) {
            if (item.type == "Episode") {
                lastPlayedId = item.id
                if (item.season != null) detailSeason = item.season
            }
            startOver = fromStart
            playing = item
        }
    }

    fun open(item: VodItem, fromElsewhere: Boolean) {
        requireUnlock(item) {
            openedFromElsewhere = fromElsewhere
            if (item.type == "Episode") {
                // A half-watched episode from a resume row plays straight away.
                detail = null
                startOver = false
                playing = item
            } else {
                detail = item
                episodes = null
                episodesFor = null
                lastPlayedId = null
                detailSeason = null
            }
        }
    }

    LaunchedEffect(pendingVod) {
        val pick = pendingVod ?: return@LaunchedEffect
        open(pick, fromElsewhere = true)
        onPendingConsumed()
    }

    // Load a show's episodes when its page opens.
    LaunchedEffect(detail?.source, detail?.id) {
        val d = detail ?: return@LaunchedEffect
        if (d.type != "Series") return@LaunchedEffect
        val list = loadEpisodes(d.source, d.id)
        episodes = list
        episodesFor = "${d.source}:${d.id}"
    }

    // An episode opened from a resume row, Home or Search comes without its show's episode list.
    // It loads in the background, so the next episode can follow.
    val playingSeries = playing?.takeIf { it.type == "Episode" }?.let { p ->
        p.seriesId?.takeIf { it.isNotBlank() }?.let { id -> p.source to id }
    }
    LaunchedEffect(playingSeries) {
        val (source, seriesId) = playingSeries ?: return@LaunchedEffect
        val show = "$source:$seriesId"
        if (show == episodesFor && episodes != null) return@LaunchedEffect
        val list = loadEpisodes(source, seriesId)
        if (list.isNotEmpty()) {
            episodes = list
            episodesFor = show
        }
    }

    val castChoice = remember { CastChoice() }
    val nowPlaying = playing
    val openDetail = detail
    when {
        nowPlaying != null -> {
            // Here and not in the player, so the screen does not change rate and back between two episodes.
            DisposableEffect(Unit) {
                onDispose { DisplaySync.restore() }
            }
            val speed = remember { mutableFloatStateOf(1f) }
            val list = episodes.orEmpty()
            val at = list.indexOfFirst { it.id == nowPlaying.id && it.source == nowPlaying.source }
            // A fresh player for each title, so its saved place, its Jellyfin report and the
            // next episode prompt always belong to the title that was playing.
            key(nowPlaying.source, nowPlaying.id) {
                // Where this title was left when it moved between the phone and the TV.
                val handoff = remember { CastHandoff() }
                val next = if (at >= 0) list.getOrNull(at + 1) else null
                val client = if (nowPlaying.source == "jellyfin") jellyfin else null
                val exit = {
                    playing = null
                    resumeTick++
                    onPlaybackEnded()
                    if (openDetail == null && openedFromElsewhere) onLeaveDetail()
                }
                if (cast?.deviceName != null) {
                    CastVodScreen(
                        cast = cast,
                        item = nowPlaying,
                        handoff = handoff,
                        startOver = startOver,
                        store = userState,
                        jellyfin = client,
                        following = if (at >= 0) list.drop(at + 1) else emptyList(),
                        choice = castChoice,
                        onPlayNext = { play(it, fromStart = true) },
                        onExit = exit
                    )
                } else {
                    VodPlayer(
                        item = nowPlaying,
                        startOver = startOver,
                        store = userState,
                        jellyfin = client,
                        nextEpisode = next,
                        onPlayNext = { play(it, fromStart = true) },
                        onExit = exit,
                        speed = speed,
                        cast = cast,
                        handoff = handoff
                    )
                }
            }
        }
        openDetail != null -> {
            // Coming back from playback, this page is drawn before the player has saved its place.
            // Effects run after that, so the place is read once more.
            LaunchedEffect(Unit) { resumeTick++ }
            BackHandler {
                detail = null
                if (openedFromElsewhere) onLeaveDetail()
            }
            DetailScreen(
                item = openDetail,
                xtream = xtream,
                episodes = episodes.takeIf { episodesFor == "${openDetail.source}:${openDetail.id}" },
                store = userState,
                resumeTick = resumeTick,
                focusEpisodeId = lastPlayedId,
                season = detailSeason,
                onSeason = { detailSeason = it },
                listState = episodeList,
                onBack = {
                    detail = null
                    if (openedFromElsewhere) onLeaveDetail()
                },
                jellyfin = jellyfin,
                onWatchedChanged = onWatchedChanged,
                onPlay = { item, fromStart -> play(item, fromStart) }
            )
        }
        else -> Library(
            nav = nav,
            shelves = shelves,
            hasSource = settings.hasJellyfin || settings.hasXtream,
            listState = libraryList,
            rowState = { key -> rowStates.getOrPut(key) { LazyListState() } },
            focus = libraryFocus,
            onOpen = { f, item ->
                libraryFocus = f
                open(item, fromElsewhere = false)
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Library(
    nav: NavActions,
    shelves: VodShelves,
    hasSource: Boolean,
    listState: LazyListState,
    rowState: (String) -> LazyListState,
    focus: LibraryFocus?,
    onOpen: (LibraryFocus, VodItem) -> Unit
) {
    // Grouping thousands of titles runs when the shelves change, not on every focus move.
    val rows = remember(shelves) { libraryRows(shelves) }
    var focused by remember { mutableStateOf(rows.firstOrNull()?.items?.firstOrNull()) }
    val target = remember(rows, focus) { focusTarget(rows, focus) }
    val requester = remember { FocusRequester() }
    val firstCard = remember { FocusRequester() }
    val hasRows = rows.isNotEmpty()
    LaunchedEffect(hasRows) {
        val (r, i) = target ?: return@LaunchedEffect
        withFrameNanos { }
        // A card below the fold or far along its row is not composed yet, so scroll to it first.
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == r }) listState.scrollToItem(r)
        val row = rowState(rows[r].key)
        if (row.layoutInfo.visibleItemsInfo.none { it.index == i }) row.scrollToItem(i)
        withFrameNanos { }
        if (runCatching { requester.requestFocus() }.isFailure) runCatching { firstCard.requestFocus() }
    }

    TabScaffold(Tab.OnDemand, nav, modifier = Modifier.background(Tv.Bg)) { narrow ->
        val side = gutter(narrow)
        // The large title and picture follow the highlight. A phone has none, and a tap opens the title's page.
        val shown = focused.takeUnless { LocalTouch.current }
        if (shown != null && !narrow) {
            Box(Modifier.align(Alignment.TopEnd).width(620.dp).height(330.dp)) {
                AsyncImage(
                    model = shown.backdropUrl ?: shown.posterUrl.takeIf { it.isNotBlank() },
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().alpha(0.8f).artBlur(LocalArtBlur.current(shown))
                )
                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Tv.Bg, 0.5f to Tv.Bg.copy(alpha = 0.3f), 1f to Color.Transparent)))
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Tv.Bg.copy(alpha = 0.5f), 0.25f to Color.Transparent, 0.4f to Color.Transparent, 1f to Tv.Bg)))
            }
        }
        when {
            !hasSource -> EmptyState(
                "No movies or shows yet",
                "Add a Jellyfin server in Settings, or sign in to a TV provider that includes movies and shows.",
                Modifier.align(Alignment.Center)
            )
            shelves.loading && rows.isEmpty() -> EmptyState("Loading your library", null, Modifier.align(Alignment.Center))
            rows.isEmpty() && shelves.error != null -> EmptyState("Your library did not load", shelves.error, Modifier.align(Alignment.Center))
            rows.isEmpty() -> EmptyState("Nothing here yet", "Movies and shows you add show up here.", Modifier.align(Alignment.Center))
            else -> {
                if (shown != null) {
                    Column(
                        Modifier.padding(start = side, end = side, top = 62.dp).widthIn(max = 540.dp).height(if (narrow) 110.dp else 136.dp),
                        verticalArrangement = Arrangement.Bottom
                    ) {
                        Text(cleanDisplayName(shown.seriesName ?: shown.name), style = if (narrow) TvType.Title else TvType.Hero.copy(fontSize = TvType.Headline.fontSize * 1.2f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            metaParts(shown).forEach { Text(it, style = TvType.Small, color = Tv.Ink2) }
                            Badge(if (shown.source == "jellyfin") "Your library" else "From your provider")
                        }
                        shown.overview?.let {
                            Spacer(Modifier.height(6.dp))
                            Text(it, style = TvType.Small, color = Tv.Ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                CompositionLocalProvider(LocalBringIntoViewSpec provides rememberPivotSpec(34.dp)) {
                    LazyColumn(
                        Modifier.fillMaxSize().padding(top = underTabs(if (narrow) 176.dp else 206.dp)),
                        state = listState,
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        itemsIndexed(rows, key = { _, row -> row.key }) { r, row ->
                            Shelf(row.title, side, state = rowState(row.key)) {
                                itemsIndexed(row.items, key = { _, item -> keyOf(item) }) { i, item ->
                                    var mod: Modifier = Modifier
                                    if (target != null && r == target.first && i == target.second) mod = mod.focusRequester(requester)
                                    if (r == 0 && i == 0) mod = mod.focusRequester(firstCard)
                                    val click = { onOpen(LibraryFocus(row.key, keyOf(item), i), item) }
                                    // Next up shows the show's title and episode label the same way, so it uses the wide card too.
                                    if (row.title == "Continue watching" || row.title == "Next up") {
                                        ResumeCard(item, onClick = click, modifier = mod, onFocus = { if (it) focused = item })
                                    } else {
                                        PosterCard(item, onClick = click, modifier = mod, onFocus = { if (it) focused = item })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun metaParts(item: VodItem): List<String> = listOfNotNull(
    item.year?.toString(),
    when (item.type) {
        "Series" -> "Series"
        "Episode" -> episodeLabel(item)
        else -> item.runtimeMinutes?.let { minutesText(it.toLong()) }
    }
)

/** The page for one movie or show. Movies offer Resume and Start over. Shows list their seasons and episodes. */
@Composable
private fun DetailScreen(
    item: VodItem,
    xtream: XtreamClient?,
    episodes: List<VodItem>?,
    store: UserStateStore,
    resumeTick: Int,
    focusEpisodeId: String?,
    season: Int?,
    onSeason: (Int) -> Unit,
    listState: LazyListState,
    /** The back arrow on a phone. Back does the same. */
    onBack: () -> Unit,
    jellyfin: JellyfinClient?,
    onWatchedChanged: () -> Unit,
    onPlay: (VodItem, Boolean) -> Unit
) {
    var details by remember(item.id) { mutableStateOf(item) }
    LaunchedEffect(item.id) {
        if (item.source == "xtream" && item.type == "Movie" && item.overview.isNullOrBlank() && xtream != null) {
            val extra = withContext(Dispatchers.IO) { runCatching { xtream.movieDetails(item.id) }.getOrNull() }
            if (extra != null) {
                details = item.copy(
                    name = extra.name.ifBlank { item.name },
                    year = extra.year ?: item.year,
                    overview = extra.overview ?: item.overview,
                    backdropUrl = extra.backdropUrl ?: item.backdropUrl,
                    runtimeMinutes = extra.runtimeMinutes ?: item.runtimeMinutes
                )
            }
        }
    }
    val primary = remember { FocusRequester() }
    val episodeFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val isSeries = item.type == "Series"
    // Watched state changed on this page. Lists below it read these, so they show the change at once.
    var watchedTick by remember(item.id) { mutableIntStateOf(0) }
    var movieWatched by remember(item.id, resumeTick) { mutableStateOf(store.watchedHere(item) ?: item.played) }
    var episodeOverrides by remember(item.id) { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var watchedNote by remember(item.id) { mutableStateOf<String?>(null) }
    val resumeMs = remember(item.id, resumeTick, watchedTick) { if (isSeries) 0L else store.resumePosition(item) }

    val list = episodes.orEmpty()
    // This show's episodes with a saved place, most recent first, with how far each got.
    val saved = remember(episodes, resumeTick, watchedTick) {
        val byKey = list.associateBy { keyOf(it) }
        store.continueWatching().mapNotNull { (entry, _) -> byKey[keyOf(entry)]?.let { it to (entry.progress ?: 0f) } }
    }
    val watched = remember(saved) { saved.filter { it.second >= WATCHED_FRACTION }.map { it.first.id }.toSet() }
    // An episode is watched when the viewer marked it, or when Jellyfin or a saved place says so.
    fun isWatched(ep: VodItem): Boolean = episodeOverrides[ep.id] ?: store.watchedHere(ep) ?: (ep.played || ep.id in watched)
    // For a show, Resume picks the episode watched most recently. When that one was watched to the
    // end, the one after it plays. Otherwise the first unwatched one.
    val latest = saved.firstOrNull()
    val resumeEpisode = latest?.takeIf { it.second < WATCHED_FRACTION }?.first
    val startEpisode = resumeEpisode
        ?: latest?.first?.let { done -> list.getOrNull(list.indexOfFirst { it.id == done.id } + 1) }
        ?: list.firstOrNull { !isWatched(it) }
        ?: list.firstOrNull()
    val seasons = remember(episodes) { list.mapNotNull { it.season }.distinct().sorted() }
    val shownSeason = season?.takeIf { it in seasons } ?: startEpisode?.season ?: seasons.firstOrNull()
    val shown = remember(episodes, shownSeason) { list.filter { shownSeason == null || it.season == shownSeason } }

    val touch = LocalTouch.current
    LaunchedEffect(item.id, episodes != null, resumeMs > 0) {
        // Only moves the highlight, so there is nothing to do on a phone. The list keeps its own place.
        if (touch) return@LaunchedEffect
        withFrameNanos { }
        val at = focusEpisodeId?.let { id -> shown.indexOfFirst { it.id == id } } ?: -1
        if (at >= 0) {
            // An episode below the fold is not composed, so scroll to it before asking for focus.
            if (listState.layoutInfo.visibleItemsInfo.none { it.index == at }) listState.scrollToItem(at)
            withFrameNanos { }
            if (runCatching { episodeFocus.requestFocus() }.isSuccess) return@LaunchedEffect
        }
        runCatching { primary.requestFocus() }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Tv.Bg)) {
        val narrow = maxWidth < 600.dp
        val side = gutter(narrow)
        // Upright on a phone the picture is a banner across the top. Anywhere else it fills the right side.
        val banner = LocalTouch.current && narrow
        Box(
            if (banner) Modifier.fillMaxWidth().aspectRatio(16f / 9f)
            else Modifier.align(Alignment.TopEnd).fillMaxHeight().width(maxWidth * 0.72f)
        ) {
            AsyncImage(
                model = details.backdropUrl ?: details.posterUrl.takeIf { it.isNotBlank() },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().alpha(0.55f).artBlur(LocalArtBlur.current(details))
            )
            if (!banner) Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Tv.Bg, 0.55f to Tv.Bg.copy(alpha = 0.2f), 1f to Color.Transparent)))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Tv.Bg)))
        }

        // Marks titles watched or unwatched on the Jellyfin server, then here. Unwatched also clears the saved place.
        fun setWatched(targets: List<VodItem>, watchedNow: Boolean) {
            val c = jellyfin ?: return
            val remote = targets.filter { it.source == "jellyfin" }
            scope.launch {
                val done = withContext(Dispatchers.IO) {
                    remote.map { t -> runCatching { c.setPlayed(t.id, watchedNow) }.isSuccess }
                }
                val ok = remote.filterIndexed { i, _ -> done[i] }
                if (ok.isNotEmpty()) {
                    ok.forEach { store.clearResume(it, watchedNow) }
                    if (!isSeries) movieWatched = watchedNow
                    episodeOverrides = episodeOverrides + ok.associate { it.id to watchedNow }
                    watchedTick++
                    onWatchedChanged()
                }
                watchedNote = if (ok.size == remote.size) null else "Jellyfin did not update every title. Try again."
            }
        }

        // On a phone it comes after the buttons, which keeps Play near the top, and a tap shows the rest of it.
        var wholeOverview by remember(item.id) { mutableStateOf(false) }
        val overview: @Composable () -> Unit = {
            details.overview?.let {
                Text(
                    it,
                    style = TvType.Body,
                    color = Tv.Ink2,
                    maxLines = if (wholeOverview) Int.MAX_VALUE else if (narrow) 4 else 6,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (touch) Modifier.clickable { wholeOverview = !wholeOverview } else Modifier
                )
            }
        }

        val info: @Composable ColumnScope.() -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Badge(if (isSeries) "Series" else "Movie")
                metaParts(details).filter { it != "Series" }.forEach { Text(it, style = TvType.Small, color = Tv.Ink2) }
                if (isSeries && seasons.isNotEmpty()) Text("${seasons.size} season${if (seasons.size == 1) "" else "s"}", style = TvType.Small, color = Tv.Ink2)
            }
            Text(cleanDisplayName(details.name), style = TvType.Display, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (!touch) overview()
            if (!isSeries && resumeMs > 0) {
                val total = item.runtimeMinutes?.let { it * 60_000L }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (total != null) ProgressBar(resumeMs.toFloat() / total, Modifier.width(160.dp), color = Tv.Accent)
                    Text("Stopped at ${formatPosition(resumeMs)}", style = TvType.Caption, color = Tv.Ink3)
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.scrollingButtons(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                when {
                    !isSeries && resumeMs > 0 -> {
                        PillButton("Resume from ${formatPosition(resumeMs)}", { onPlay(item, false) }, icon = TvIcons.Play, modifier = Modifier.focusRequester(primary))
                        PillButton("Start over", { onPlay(item, true) }, icon = TvIcons.Replay)
                    }
                    !isSeries -> PillButton("Play", { onPlay(item, true) }, icon = TvIcons.Play, modifier = Modifier.focusRequester(primary))
                    episodes == null -> PillButton(
                        "Loading episodes",
                        {},
                        enabled = false,
                        modifier = Modifier.focusRequester(primary)
                    )
                    startEpisode != null -> {
                        val label = episodeLabel(startEpisode)?.let { " $it" }.orEmpty()
                        PillButton(
                            (if (resumeEpisode != null) "Resume" else "Play") + label,
                            { onPlay(startEpisode, resumeEpisode == null) },
                            icon = TvIcons.Play,
                            modifier = Modifier.focusRequester(primary)
                        )
                    }
                    else -> PillButton(
                        "No episodes found",
                        {},
                        enabled = false,
                        modifier = Modifier.focusRequester(primary)
                    )
                }
            }
            if (item.source == "jellyfin" && jellyfin != null && (!isSeries || shown.isNotEmpty())) {
                val seasonWatched = isSeries && shown.all { isWatched(it) }
                val label = when {
                    isSeries && seasonWatched -> "Mark season unwatched"
                    isSeries -> "Mark season watched"
                    movieWatched -> "Mark unwatched"
                    else -> "Mark watched"
                }
                PillButton(label, {
                    if (isSeries) setWatched(shown, !seasonWatched) else setWatched(listOf(item), !movieWatched)
                }, icon = TvIcons.Check)
            }
            watchedNote?.let { Text(it, style = TvType.Caption, color = Tv.Ink3) }
            if (touch) overview()
        }

        val seasonChips: @Composable () -> Unit = {
            if (seasons.size > 1) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    seasons.forEach { s ->
                        Chip("Season $s", selected = s == shownSeason, onClick = {
                            if (s != shownSeason) {
                                onSeason(s)
                                // Upright on a phone this list holds the whole page, which stays where it is.
                                if (!(touch && narrow)) scope.launch { listState.scrollToItem(0) }
                            }
                        }, modifier = Modifier.height(tapHeight(30.dp)))
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        val episodeRow: @Composable (VodItem) -> Unit = { ep ->
            EpisodeRow(
                ep,
                resumed = resumeEpisode?.id == ep.id,
                watched = isWatched(ep),
                modifier = if (ep.id == focusEpisodeId) Modifier.focusRequester(episodeFocus) else Modifier,
                onClick = { onPlay(ep, resumeEpisode?.id != ep.id) }
            )
        }
        val episodesList: @Composable ColumnScope.() -> Unit = {
            seasonChips()
            LazyColumn(
                Modifier.weight(1f),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(2.dp),
                contentPadding = PaddingValues(vertical = 2.dp)
            ) {
                items(shown, key = { it.id }) { ep -> episodeRow(ep) }
            }
        }

        if (touch) {
            Column(Modifier.fillMaxSize()) {
                Focusable(
                    onClick = onBack,
                    modifier = Modifier.padding(start = 4.dp, top = 4.dp).size(TouchTarget),
                    shape = CircleShape,
                    contentAlignment = Alignment.Center
                ) { Icon(TvIcons.Back, contentDescription = "Back", modifier = Modifier.size(24.dp)) }
                if (narrow) {
                    LazyColumn(
                        Modifier.weight(1f).fillMaxWidth(),
                        state = listState,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        contentPadding = PaddingValues(start = side, end = side, top = 72.dp, bottom = 24.dp)
                    ) {
                        item(key = "info") {
                            Column(Modifier.padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { info() }
                        }
                        if (isSeries) {
                            item(key = "seasons") { Column { seasonChips() } }
                            items(shown, key = { "ep:" + it.id }) { ep -> episodeRow(ep) }
                        }
                    }
                } else {
                    Row(Modifier.weight(1f).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Column(
                            Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) { info() }
                        if (isSeries) Column(Modifier.weight(1f).fillMaxHeight()) { episodesList() }
                    }
                }
            }
        } else if (narrow) {
            Column(Modifier.fillMaxSize().padding(horizontal = side, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                info()
                if (isSeries) episodesList()
            }
        } else {
            Row(Modifier.fillMaxSize().padding(start = side, end = side, top = 44.dp, bottom = 20.dp), horizontalArrangement = Arrangement.spacedBy(30.dp)) {
                Column(Modifier.width(430.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { info() }
                if (isSeries) {
                    Column(Modifier.weight(1f).fillMaxHeight()) { episodesList() }
                }
            }
        }
    }
}

@Composable
private fun EpisodeRow(ep: VodItem, resumed: Boolean, watched: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Focusable(onClick = onClick, modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp)) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(112.dp, 63.dp).clip(RoundedCornerShape(7.dp))) {
                ArtPlaceholder("")
                AsyncImage(
                    model = ep.posterUrl.takeIf { it.isNotBlank() },
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().artBlur(LocalArtBlur.current(ep))
                )
                if (resumed && ep.progress != null) {
                    ProgressBar(ep.progress, Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(6.dp), color = Tv.Accent, height = 3.dp)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    listOfNotNull(ep.episode?.let { "$it." }, ep.name).joinToString(" "),
                    style = TvType.BodyStrong,
                    maxLines = if (LocalTouch.current) 2 else 1,
                    overflow = TextOverflow.Ellipsis
                )
                val bits = listOfNotNull(
                    ep.runtimeMinutes?.let { minutesText(it.toLong()) },
                    when {
                        watched -> "Watched"
                        resumed -> "In progress"
                        else -> null
                    }
                )
                if (bits.isNotEmpty()) Text(bits.joinToString(" · "), style = TvType.Caption, color = ink3)
                ep.overview?.let { Text(it, style = TvType.Caption, color = ink3, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

/**
 * Full-screen playback with the app's own controls. Any key shows them, and so does a tap on a
 * phone. OK pauses, left and right skip ten seconds, and Audio and captions picks language,
 * subtitles and picture size. Playback starts where it stopped last time, saves its place,
 * reports to Jellyfin, and plays the next episode by itself when that list is already loaded
 * and the viewer did not stop this one. One instance plays one title. Jellyfin says whether the
 * file can play as it is, and converts it when it cannot or when the player fails on it.
 * On a phone the controls are the ones in TouchPlayer.kt, and one Back leaves.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VodPlayer(
    item: VodItem,
    startOver: Boolean,
    store: UserStateStore,
    jellyfin: JellyfinClient?,
    nextEpisode: VodItem?,
    onPlayNext: (VodItem) -> Unit,
    onExit: () -> Unit,
    /** The chosen speed, which carries on to the next episode. */
    speed: MutableFloatState,
    cast: CastController? = null,
    handoff: CastHandoff? = null
) {
    val context = LocalContext.current
    val lifecycle = (context as? ComponentActivity)?.lifecycle
    val player = remember { newPlayer(context) }
    // Why the title stopped, or null while it plays. Set by the player's error and cleared by Try again.
    var failure by remember { mutableStateOf<TitleFailure?>(null) }
    val failed = failure != null
    // Counts the times the title is loaded, so Try again loads it again from the saved place.
    var attempt by remember { mutableIntStateOf(0) }
    var controls by remember { mutableStateOf(true) }
    // True while a list is open beside the picture, and which one.
    var tracks by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf(VodPanel.Tracks) }
    fun open(which: VodPanel) {
        panel = which
        tracks = true
    }
    // How the title is being played, or null until that is known. A new request loads it again in place.
    var plan by remember { mutableStateOf<TitlePlan?>(null) }
    var request by remember { mutableStateOf(TitleRequest()) }
    var loadedRequest by remember { mutableStateOf<TitleRequest?>(null) }
    // A track picked from the server's list, to be selected once the player has it.
    var pickedAudio by remember { mutableStateOf<Int?>(null) }
    var pickedSubtitle by remember { mutableStateOf<Int?>(null) }
    var actualSpeed by remember { mutableFloatStateOf(1f) }
    var chapters by remember(item.id) { mutableStateOf<List<Chapter>>(emptyList()) }
    var autoSkipped by remember(item.id) { mutableStateOf(emptySet<PlaybackSegment>()) }
    var picking by remember { mutableStateOf(false) }
    var playingNow by remember { mutableStateOf(true) }
    // Playing or paused as the viewer chose, which stays steady while the stream buffers.
    var wantsPlay by remember { mutableStateOf(true) }
    val touch = LocalTouch.current
    val turn = if (touch) rememberScreenTurn() else null
    var loading by remember { mutableStateOf(true) }
    var ended by remember { mutableStateOf(false) }
    // The skip a double tap just made, shown on that side of the picture for a moment.
    var tapped by remember { mutableLongStateOf(0L) }
    var tapTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(tapTick) {
        delay(700)
        tapped = 0L
    }
    var visible by remember { mutableStateOf(lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) != false) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var lastKey by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var resizeMode by remember { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    val latestNext by rememberUpdatedState(nextEpisode)
    val latestOnNext by rememberUpdatedState(onPlayNext)
    val latestExit by rememberUpdatedState(onExit)
    var pendingNext by remember { mutableStateOf<VodItem?>(null) }
    // Set when the viewer pauses, stops, or cancels the next episode. Finishing on its own leaves this false.
    val viewerStopped = remember { mutableStateOf(false) }
    LaunchedEffect(pendingNext?.id) {
        val next = pendingNext ?: return@LaunchedEffect
        delay(10_000)
        if (pendingNext?.id == next.id) latestOnNext(next)
    }
    val root = remember { FocusRequester() }
    val seek = remember { FocusRequester() }
    val playNow = remember { FocusRequester() }
    val skipFocus = remember { FocusRequester() }
    val vodPrefs = remember { VodPrefs(context) }
    var subtitleStyle by remember { mutableStateOf(vodPrefs.subtitleStyle()) }
    // Jellyfin's seek thumbnails and skip markers. Both are missing for Xtream titles and older servers.
    var previews by remember(item.id) { mutableStateOf<TrickplayPreviews?>(null) }
    var segments by remember(item.id) { mutableStateOf<List<PlaybackSegment>>(emptyList()) }
    // The thumbnail above the seek bar after a skip or a tap. It stays for a moment, then goes.
    var scrubTarget by remember { mutableStateOf<Long?>(null) }
    var scrubTick by remember { mutableIntStateOf(0) }
    var scrubImage by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(item.id) {
        val c = jellyfin ?: return@LaunchedEffect
        val (info, found) = withContext(Dispatchers.IO) {
            runCatching { c.trickplay(item.id) }.getOrNull() to runCatching { c.segments(item.id) }.getOrDefault(emptyList())
        }
        previews = info?.let { inf -> TrickplayPreviews(inf) { tile -> runCatching { c.trickplayTile(item.id, inf.width, tile) }.getOrNull() } }
        segments = found.filter { vodPrefs.segmentAction(it.kind) != SegmentAction.Ignore }
        chapters = withContext(Dispatchers.IO) { runCatching { c.chapters(item.id) }.getOrDefault(emptyList()) }
    }
    LaunchedEffect(scrubTick) {
        if (scrubTick == 0) return@LaunchedEffect
        val at = scrubTarget ?: return@LaunchedEffect
        scrubImage = withContext(Dispatchers.IO) { previews?.thumbnail(at) }?.asImageBitmap()
        delay(2_000)
        scrubTarget = null
    }

    // A finger on the seek bar moves faster than thumbnails load, so only the latest place is fetched next.
    if (touch) {
        LaunchedEffect(previews) {
            val source = previews ?: return@LaunchedEffect
            snapshotFlow { scrubTarget }.filterNotNull().conflate().collect { at ->
                scrubImage = withContext(Dispatchers.IO) { source.thumbnail(at) }?.asImageBitmap()
            }
        }
    }

    fun savePosition() {
        val d = player.duration
        if (d > 0) store.saveResume(item.copy(runtimeMinutes = (d / 60_000L).toInt()), player.currentPosition, d)
    }

    fun matchScreen() {
        val activity = context as? ComponentActivity ?: return
        val rate = plan?.frameRate ?: player.videoFormat?.frameRate ?: return
        DisplaySync.applyTitle(activity, rate, PlayerOptionsStore(context).load())
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                val why = titleFailure(error.errorCode)
                val now = plan
                when {
                    jellyfin == null || now == null -> failure = why
                    // The player could not read the file after all, so the server converts it.
                    why == TitleFailure.FORMAT && !now.converting && request.convert == Convert.No ->
                        request = request.copy(convert = Convert.Picture)
                    // A subtitle that does not load stops the whole title, so try once without them.
                    why != TitleFailure.OTHER && now.sideSubtitles.isNotEmpty() && !request.noSideSubtitles ->
                        request = request.copy(noSideSubtitles = true)
                    else -> failure = why
                }
            }

            override fun onTracksChanged(now: Tracks) {
                val p = plan ?: return
                // Changing a language reports the old tracks once more, before the new request has loaded.
                if (now.groups.isEmpty() || loadedRequest != request) return
                // A track the player cannot decode is left out without an error: a picture with no
                // sound, or sound with no picture. The server can convert that part.
                if (jellyfin != null && !p.converting && request.convert == Convert.No) {
                    val noPicture = !now.isTypeSupported(C.TRACK_TYPE_VIDEO, true)
                    val noSound = p.audio.isNotEmpty() && !now.isTypeSupported(C.TRACK_TYPE_AUDIO, true)
                    if (noPicture || noSound) {
                        request = request.copy(convert = if (noPicture) Convert.Picture else Convert.Sound)
                        return
                    }
                }
                val audio = pickedAudio?.let { picked ->
                    now.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.getOrNull(p.audio.indexOfFirst { it.index == picked })
                }.takeIf { !p.converting }
                // Merging the files together puts a prefix on the id this was given.
                val subtitle = pickedSubtitle?.let { picked ->
                    now.groups.firstOrNull { g -> g.type == C.TRACK_TYPE_TEXT && g.getTrackFormat(0).id?.endsWith(sideSubtitleId(picked)) == true }
                }
                pickedAudio = null
                pickedSubtitle = null
                val picks = listOfNotNull(audio, subtitle)
                if (picks.isNotEmpty()) {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .apply { picks.forEach { setOverrideForType(TrackSelectionOverride(it.mediaTrackGroup, 0)) } }
                        .build()
                }
            }

            override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
                actualSpeed = playbackParameters.speed
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playingNow = isPlaying
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                wantsPlay = playWhenReady
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                loading = playbackState == Player.STATE_BUFFERING
                ended = playbackState == Player.STATE_ENDED
                if (playbackState == Player.STATE_READY) matchScreen()
                if (playbackState == Player.STATE_ENDED) {
                    val next = latestNext
                    if (next != null && !viewerStopped.value) {
                        // The episode list was already loaded, so the next one follows on its own.
                        // The countdown takes over the screen, and its buttons take the remote.
                        tracks = false
                        controls = false
                        pendingNext = next
                    } else if (next != null) {
                        // The viewer stopped this one, so the next episode stays where it is.
                        controls = true
                        pendingNext = null
                    } else {
                        latestExit()
                    }
                }
            }
        }
        player.addListener(listener)
        onDispose {
            savePosition()
            // Only a title that got as far as loading has a place worth handing over.
            if (player.duration > 0) handoff?.positionMs = player.currentPosition
            // Before the plan is in, nothing is loaded, and reporting the start would lose the saved place.
            val last = plan
            if (last != null) jellyfin?.let { c ->
                val at = player.currentPosition
                Thread { runCatching { c.reportStopped(item.id, at, last) } }.start()
            }
            player.removeListener(listener)
            player.release()
        }
    }

    // Google Home, the Google TV Now Playing panel and Home Assistant hear about the title while it
    // is on screen. Released before the player, because effects are disposed in reverse order.
    val nowPlaying = remember { NowPlayingSession(context, "vod", player).apply { seekable = true } }
    DisposableEffect(nowPlaying) {
        onDispose {
            nowPlaying.release()
            HomeAssistantReporter.clear("vod")
        }
    }
    SideEffect {
        nowPlaying.onNext = latestNext?.let { next -> { latestOnNext(next) } }
    }
    val info = remember(item) { vodNowPlaying(item) }
    LaunchedEffect(visible, failed, wantsPlay) {
        if (!visible || failed) {
            nowPlaying.show(null)
            HomeAssistantReporter.clear("vod")
            return@LaunchedEffect
        }
        nowPlaying.show(info)
        HomeAssistantReporter.report("vod", if (wantsPlay) HA_PLAYING else HA_PAUSED, info)
    }

    // Leaving the app (Home on the remote) pauses, saves the place and reports it. Coming back
    // shows the controls and stays paused. A pending next episode waits for the viewer instead.
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    player.pause()
                    // Off screen, nothing may start it again. Screens do not redraw now, so this is not left to an effect.
                    visible = false
                    nowPlaying.show(null)
                    pendingNext = null
                    savePosition()
                    val now = plan
                    if (now != null) jellyfin?.let { c ->
                        val at = player.currentPosition
                        Thread { runCatching { c.reportProgress(item.id, at, true, now) } }.start()
                    }
                }
                Lifecycle.Event.ON_START -> {
                    visible = true
                    controls = true
                    lastKey = System.currentTimeMillis()
                }
                else -> Unit
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }

    LaunchedEffect(item.streamUrl, attempt, request) {
        failure = null
        loading = true
        val wanted = request
        val before = plan
        // A changed request carries on from where playback is. Starting, or trying again, uses the saved place.
        val inPlace = before != null && loadedRequest != wanted
        val fresh = jellyfin?.let { c ->
            withContext(Dispatchers.IO) {
                runCatching {
                    c.planTitle(
                        item, deviceSupport(context, PlayerOptionsStore(context).load()), wanted,
                        TrackMemory.audioLanguage(context), TrackMemory.captions(context)
                    )
                }.getOrNull()
            }
        } ?: TitlePlan(url = item.streamUrl, converting = false, mediaSourceId = item.id)
        val start = if (inPlace) player.currentPosition
        else handoff?.take() ?: if (startOver) 0L else store.resumePosition(item)
        val carryOn = !inPlace || player.playWhenReady
        plan = fresh
        loadedRequest = wanted
        val started = runCatching {
            // A caption drawn into the picture is the only one to show, so the player adds none of its own.
            val captionsOff = fresh.drawnSubtitle != null || TrackMemory.captions(context)?.isBlank() == true
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .clearOverrides()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, captionsOff)
                .build()
            player.setMediaItem(titleMediaItem(fresh, wanted, jellyfin, item.id), start)
            player.setPlaybackSpeed(speed.floatValue)
            player.prepare()
            // A title that starts while the app is in the background waits, paused.
            player.playWhenReady = carryOn && lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) != false
            controls = true
            lastKey = System.currentTimeMillis()
        }.isSuccess
        if (!started) {
            failure = TitleFailure.OTHER
            return@LaunchedEffect
        }
        jellyfin?.let { c ->
            withContext(Dispatchers.IO) {
                before?.takeIf { it.converting }?.playSession?.let { runCatching { c.stopEncoding(it) } }
                runCatching { c.reportStart(item.id, start, fresh) }
            }
        }
    }

    // Every ten seconds: save the position here, and tell Jellyfin where playback is.
    LaunchedEffect(item.streamUrl) {
        while (true) {
            delay(10_000)
            val now = plan ?: continue
            val moving = player.isPlaying
            if (moving) savePosition()
            // The server drops a conversion it hears nothing about, so a paused one is reported too.
            if (moving || (now.converting && visible && !failed)) {
                jellyfin?.let { c ->
                    val at = player.currentPosition
                    withContext(Dispatchers.IO) { runCatching { c.reportProgress(item.id, at, !moving, now) } }
                }
            }
        }
    }

    // Every half second while the controls show, and every second while they are hidden, so the rest of the
    // screen is not redrawn twice a second for a bar nobody can see.
    LaunchedEffect(Unit) {
        while (true) {
            position = player.currentPosition
            duration = player.duration.coerceAtLeast(0L)
            delay(if (controls) 500L else 1_000L)
        }
    }
    val retry = remember { FocusRequester() }
    LaunchedEffect(failure) {
        if (failure == null || failure == TitleFailure.FORMAT) return@LaunchedEffect
        withFrameNanos { }
        runCatching { retry.requestFocus() }
    }

    // The controls hide after five seconds without a key, unless paused.
    // A skip button is up while the intro or credits play, so the controls stay until it is gone.
    // The other parts can run for minutes, so there they hide as usual and any key brings the button back.
    val inSegment = if (pendingNext == null) activeSegment(segments, position) else null
    // One to skip by itself goes once. Going back into it plays it, with the button to skip again.
    val autoSkip = inSegment != null && inSegment !in autoSkipped && vodPrefs.segmentAction(inSegment.kind) == SegmentAction.Skip
    val segmentNow = inSegment.takeIf { !autoSkip }
    val segmentKey = segmentNow?.let { it.kind to it.startMs }
    LaunchedEffect(segmentKey) {
        // On a phone the skip button shows by itself, so the controls need not cover the picture.
        if (segmentKey != null && !touch) {
            controls = true
            lastKey = System.currentTimeMillis()
        }
    }
    // On a phone they also stay while the title loads, so the screen is never empty.
    val holdControls = segmentNow?.kind == SegmentKind.Intro || segmentNow?.kind == SegmentKind.Outro
    LaunchedEffect(controls, lastKey, playingNow, tracks, segmentKey, touch && loading) {
        if (controls && playingNow && !tracks && (if (touch) !loading else !holdControls)) {
            delay(if (segmentKey != null) 8000 else 5000)
            controls = false
        }
    }

    // One place decides where focus goes: the countdown, the seek bar, or the picture itself.
    LaunchedEffect(controls, tracks, pendingNext, segmentKey) {
        withFrameNanos { }
        runCatching {
            when {
                pendingNext != null -> playNow.requestFocus()
                tracks -> Unit
                controls && segmentKey != null -> skipFocus.requestFocus()
                controls -> seek.requestFocus()
                else -> root.requestFocus()
            }
        }
    }

    fun showScrub(at: Long) {
        scrubTarget = at
        scrubTick++
    }

    fun skip(ms: Long) {
        if (pendingNext != null) return
        val d = player.duration
        val target = (player.currentPosition + ms).coerceAtLeast(0L).let { if (d > 0) it.coerceAtMost(d - 1000) else it }
        player.seekTo(target)
        position = target
        lastKey = System.currentTimeMillis()
        showScrub(target)
    }

    fun seekToFraction(fraction: Float) {
        val d = player.duration
        if (d <= 0 || pendingNext != null) return
        val target = (d * fraction.coerceIn(0f, 1f)).toLong().coerceIn(0L, (d - 1000).coerceAtLeast(0L))
        player.seekTo(target)
        position = target
        lastKey = System.currentTimeMillis()
        showScrub(target)
    }

    fun skipSegment(seg: PlaybackSegment) {
        val d = player.duration
        val target = if (d > 0) seg.endMs.coerceAtMost(d - 1000) else seg.endMs
        player.seekTo(target)
        position = target
        lastKey = System.currentTimeMillis()
    }

    // Waits for the length, because until then the title is not at its starting place yet.
    LaunchedEffect(inSegment, autoSkip, duration > 0L) {
        if (inSegment != null && autoSkip && duration > 0L) {
            autoSkipped = autoSkipped + inSegment
            skipSegment(inSegment)
        }
    }

    fun resume() {
        viewerStopped.value = false
        // A title that has ended starts again from the beginning.
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
        player.play()
    }

    fun togglePause() {
        // While the next episode counts down, the one that ended stays ended.
        if (pendingNext != null) return
        lastKey = System.currentTimeMillis()
        // The phone's button shows Pause while the title is still loading, so it pauses then too.
        if (if (touch) wantsPlay && !ended else player.isPlaying) {
            viewerStopped.value = true
            player.pause()
        } else {
            resume()
        }
    }

    BackHandler(enabled = !tracks && controls && pendingNext == null) { if (touch) onExit() else controls = false }
    BackHandler(enabled = !tracks && !controls && pendingNext == null) { onExit() }
    // During the countdown, Back leaves the player.
    BackHandler(enabled = pendingNext != null) { onExit() }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                lastKey = System.currentTimeMillis()
                val code = ev.nativeKeyEvent.keyCode
                if (pendingNext != null) {
                    // The countdown's buttons take the arrows and OK. Media keys do nothing, so the
                    // episode that ended does not start again. Stop cancels the next episode.
                    return@onPreviewKeyEvent when (code) {
                        KeyEvent.KEYCODE_MEDIA_STOP -> {
                            viewerStopped.value = true
                            pendingNext = null
                            controls = true
                            lastKey = System.currentTimeMillis()
                            true
                        }
                        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
                        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND -> true
                        else -> false
                    }
                }
                when (code) {
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { togglePause(); controls = true; return@onPreviewKeyEvent true }
                    KeyEvent.KEYCODE_MEDIA_PLAY -> { resume(); return@onPreviewKeyEvent true }
                    KeyEvent.KEYCODE_MEDIA_PAUSE -> { viewerStopped.value = true; player.pause(); controls = true; return@onPreviewKeyEvent true }
                    KeyEvent.KEYCODE_MEDIA_STOP -> { viewerStopped.value = true; player.pause(); controls = true; return@onPreviewKeyEvent true }
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { skip(30_000); controls = true; return@onPreviewKeyEvent true }
                    KeyEvent.KEYCODE_MEDIA_REWIND -> { skip(-10_000); controls = true; return@onPreviewKeyEvent true }
                }
                if (tracks || controls) return@onPreviewKeyEvent false
                when (code) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> togglePause()
                    KeyEvent.KEYCODE_DPAD_LEFT -> skip(-10_000)
                    KeyEvent.KEYCODE_DPAD_RIGHT -> skip(10_000)
                    KeyEvent.KEYCODE_BACK -> return@onPreviewKeyEvent false
                }
                controls = true
                true
            }
            .focusRequester(root)
            .focusable()
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    isFocusable = false
                    isFocusableInTouchMode = false
                }.also { it.player = player }
            },
            update = {
                it.resizeMode = resizeMode
                applySubtitleStyle(it, subtitleStyle)
            },
            modifier = Modifier.fillMaxSize()
        )

        // Touch: a tap on the picture shows or hides the controls. Taps on a button go to the button.
        val showOrHide = {
            if (!tracks && pendingNext == null) {
                controls = !controls
                lastKey = System.currentTimeMillis()
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .then(
                    if (touch) {
                        Modifier.pictureGestures(
                            onTap = showOrHide,
                            onDoubleTap = { x, width ->
                                val by = doubleTapSkip(x, width)
                                if (by == 0L) {
                                    showOrHide()
                                } else if (!tracks && pendingNext == null) {
                                    skip(by)
                                    tapped = by
                                    tapTick++
                                }
                            }
                        )
                    } else {
                        Modifier.pointerInput(Unit) { detectTapGestures(onTap = { showOrHide() }) }
                    }
                )
        )

        if (turn != null && failure == null && pendingNext == null && !tracks) {
            val skipNow = segmentNow?.let { seg -> seg.kind.skipLabel to { skipSegment(seg) } }
            if (controls) {
                val episode = item.type == "Episode"
                TouchVodControls(
                    title = cleanDisplayName(item.seriesName ?: item.name),
                    subtitle = if (episode) listOfNotNull(episodeLabel(item), item.name.takeIf { item.seriesName != null }).joinToString(" · ") else item.year?.toString(),
                    playing = wantsPlay && !ended,
                    loading = loading,
                    position = position,
                    duration = duration,
                    image = scrubImage,
                    turn = turn,
                    skipSegment = skipNow,
                    actions = VodTouchActions(
                        back = onExit,
                        togglePlay = { togglePause() },
                        skip = { skip(it) },
                        scrub = {
                            lastKey = System.currentTimeMillis()
                            scrubTarget = it
                        },
                        seek = { if (duration > 0L) seekToFraction(it.toFloat() / duration) },
                        tracks = { open(VodPanel.Tracks) },
                        next = nextEpisode?.let { next -> { onPlayNext(next) } },
                        speed = { open(VodPanel.Speed) },
                        chapters = if (chapters.isEmpty()) null else ({ open(VodPanel.Chapters) })
                    ),
                    onCast = cast?.let { { picking = true } }
                )
            } else if (skipNow != null) {
                PillButton(skipNow.first, skipNow.second, icon = TvIcons.Next, modifier = Modifier.align(Alignment.BottomEnd).padding(24.dp))
            }
            if (tapped != 0L) {
                TouchStatus(
                    if (tapped < 0L) "Back 10 seconds" else "Forward 10 seconds",
                    Modifier.align(if (tapped < 0L) Alignment.CenterStart else Alignment.CenterEnd)
                )
            }
        }

        if (picking && cast != null) {
            BackHandler { picking = false }
            Box(Modifier.fillMaxSize().background(Color(0x73000000)).pictureGestures(onTap = { picking = false }))
            CastSheet(cast, onClose = { picking = false }, modifier = Modifier.align(Alignment.BottomCenter))
        }

        if (!touch && controls && !tracks) {
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0xC0000000), 0.26f to Color.Transparent, 0.58f to Color.Transparent, 1f to Color(0xD9000000))))
            Column(Modifier.align(Alignment.TopStart).padding(start = 40.dp, top = 28.dp, end = 40.dp)) {
                Text(cleanDisplayName(item.seriesName ?: item.name), style = TvType.Headline, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = if (item.type == "Episode") listOfNotNull(episodeLabel(item), item.name.takeIf { item.seriesName != null }).joinToString(" · ") else item.year?.toString()
                if (!sub.isNullOrBlank()) Text(sub, style = TvType.Small, color = Tv.Ink2)
            }
            if (!playingNow) {
                Box(
                    Modifier.align(Alignment.Center).size(76.dp).clip(CircleShape).background(Color(0x8C000000)),
                    contentAlignment = Alignment.Center
                ) { Icon(TvIcons.Pause, contentDescription = "Paused", modifier = Modifier.size(30.dp)) }
            }
            Column(Modifier.align(Alignment.BottomStart).trapFocus().fillMaxWidth().padding(horizontal = 40.dp, vertical = 24.dp)) {
                SeekBar(
                    fraction = if (duration > 0) position.toFloat() / duration else 0f,
                    modifier = Modifier.focusRequester(seek),
                    onTogglePause = { togglePause() },
                    onSkip = { skip(it) },
                    onSeekTo = { seekToFraction(it) },
                    preview = scrubTarget?.let { at ->
                        ScrubPreview(
                            fraction = if (duration > 0) at.toFloat() / duration else 0f,
                            label = formatPosition(at),
                            image = scrubImage
                        )
                    }
                )
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
                    Text(formatPosition(position), style = TvType.Caption, color = Tv.Ink2)
                    Spacer(Modifier.weight(1f))
                    Text(
                        if (playingNow) "◀ ▶ skip 10 seconds · OK pauses" else "Paused · OK plays",
                        style = TvType.Caption,
                        color = Tv.Ink2
                    )
                    Spacer(Modifier.weight(1f))
                    Text(if (duration > 0) formatPosition(duration) else "", style = TvType.Caption, color = Tv.Ink2)
                }
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    segmentNow?.let { seg ->
                        PillButton(
                            seg.kind.skipLabel,
                            { skipSegment(seg) },
                            icon = TvIcons.Next,
                            modifier = Modifier.focusRequester(skipFocus)
                        )
                    }
                    PillButton(if (playingNow) "Pause" else "Play", { togglePause() }, icon = if (playingNow) TvIcons.Pause else TvIcons.Play)
                    PillButton("Audio and captions", { open(VodPanel.Tracks) }, icon = TvIcons.Captions)
                    PillButton(if (speed.floatValue == 1f) "Speed" else "Speed ${speedLabel(speed.floatValue)}", { open(VodPanel.Speed) })
                    if (chapters.isNotEmpty()) PillButton("Chapters", { open(VodPanel.Chapters) }, icon = TvIcons.List)
                    if (nextEpisode != null) {
                        PillButton("Next episode", { onPlayNext(nextEpisode) }, icon = TvIcons.Next)
                    }
                }
            }
        }

        if (touch && tracks) {
            // A tap beside the panel closes it.
            Box(Modifier.fillMaxSize().background(Color(0x73000000)).pictureGestures(onTap = { tracks = false }))
        }
        if (tracks && panel == VodPanel.Speed) {
            SpeedPanel(
                speed = speed.floatValue,
                stuck = actualSpeed != speed.floatValue,
                onPick = {
                    speed.floatValue = it
                    player.setPlaybackSpeed(it)
                },
                onClose = { tracks = false },
                modifier = Modifier.align(Alignment.CenterEnd)
            )
        }
        if (tracks && panel == VodPanel.Chapters) {
            ChapterPanel(
                chapters = chapters,
                positionMs = position,
                onPick = {
                    player.seekTo(it.startMs)
                    position = it.startMs
                    lastKey = System.currentTimeMillis()
                    tracks = false
                },
                onClose = { tracks = false },
                modifier = Modifier.align(Alignment.CenterEnd)
            )
        }
        if (tracks && panel == VodPanel.Tracks) {
            TrackPanel(
                player = player,
                resizeMode = resizeMode,
                onResize = { resizeMode = it },
                onAudioLanguage = { TrackMemory.saveAudio(context, player, it) },
                onCaptions = { enabled, language ->
                    TrackMemory.saveCaptions(context, player, enabled, language)
                    // One drawn into the picture goes away only by loading the title without it.
                    if (plan?.drawnSubtitle != null) request = request.copy(caption = null, captionPicked = true)
                },
                server = plan?.takeIf { jellyfin != null }?.let { p ->
                    ServerTracks(
                        converting = p.converting,
                        audio = p.serverAudio,
                        audioIndex = p.audioIndex.takeIf { p.converting },
                        // The one fetched on its own is in the player's list already.
                        subtitles = p.serverSubtitles.filter { it.index != p.fetchedSubtitle },
                        drawnSubtitle = p.drawnSubtitle,
                        onAudio = { track: TitleTrack ->
                            TrackMemory.saveAudio(context, player, track.language)
                            pickedAudio = track.index
                            request = request.copy(audio = track.index)
                        },
                        onSubtitle = { track: TitleTrack ->
                            TrackMemory.saveCaptions(context, player, true, track.language)
                            pickedSubtitle = track.index
                            request = request.copy(caption = track.index, captionPicked = true, noSideSubtitles = false)
                        }
                    )
                },
                onClose = { tracks = false },
                subtitleStyle = subtitleStyle,
                onSubtitleStyle = {
                    subtitleStyle = it
                    vodPrefs.saveSubtitleStyle(it)
                },
                modifier = Modifier.align(Alignment.CenterEnd)
            )
        }

        pendingNext?.let { next ->
            Column(
                Modifier
                    .align(Alignment.Center)
                    .trapFocus()
                    .then(if (touch) Modifier.padding(horizontal = 16.dp) else Modifier)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xE6101218))
                    .padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Next: ${next.name}", style = TvType.Title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Starts in a few seconds", style = TvType.Small, color = Tv.Ink2)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillButton("Play now", { latestOnNext(next) }, icon = TvIcons.Play, modifier = Modifier.focusRequester(playNow))
                    // Cancel stops the countdown only. The player stays, with its controls showing.
                    PillButton("Cancel", {
                        // Cancelling means the viewer stopped the hand-off, so a later end event does not start it again.
                        viewerStopped.value = true
                        pendingNext = null
                        controls = true
                        lastKey = System.currentTimeMillis()
                    })
                }
            }
        }

        val problem = failure
        if (problem != null) {
            Box(Modifier.fillMaxSize().background(Tv.Scrim), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    when (problem) {
                        TitleFailure.FORMAT -> EmptyState(
                            "This title will not play",
                            if (touch) "The file may use a format this phone cannot play." else "The file may use a format this TV cannot decode. Press Back to return."
                        )
                        TitleFailure.NETWORK -> EmptyState(
                            "This title could not load",
                            if (touch) "The server did not answer. Try again picks up where you stopped." else "The server did not answer. Try again picks up where you stopped. Back returns."
                        )
                        TitleFailure.OTHER -> EmptyState(
                            "This title stopped playing",
                            if (touch) "Try again picks up where you stopped." else "Try again picks up where you stopped. Back returns."
                        )
                    }
                    if (problem != TitleFailure.FORMAT) {
                        Spacer(Modifier.height(16.dp))
                        PillButton(
                            "Try again",
                            { failure = null; attempt++; request = request.copy(noSideSubtitles = false) },
                            icon = TvIcons.Replay,
                            modifier = Modifier.focusRequester(retry)
                        )
                    }
                    if (touch) {
                        Spacer(Modifier.height(12.dp))
                        PillButton("Go back", onExit, icon = TvIcons.Back)
                    }
                }
            }
        }
    }
}

/** The playback position. When focused, left and right skip ten seconds and OK pauses. A tap jumps there. */
@Composable
private fun SeekBar(
    fraction: Float,
    modifier: Modifier,
    onTogglePause: () -> Unit,
    onSkip: (Long) -> Unit,
    onSeekTo: (Float) -> Unit,
    preview: ScrubPreview? = null
) {
    var focused by remember { mutableStateOf(false) }
    val latestSeekTo by rememberUpdatedState(onSeekTo)
    Focusable(
        onClick = onTogglePause,
        modifier = modifier
            .fillMaxWidth()
            .height(22.dp)
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (ev.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> { onSkip(-10_000); true }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { onSkip(10_000); true }
                    else -> false
                }
            },
        shape = RoundedCornerShape(11.dp),
        look = FocusLook.Ring,
        focusScale = 1f,
        onFocus = { focused = it },
        contentAlignment = Alignment.CenterStart
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp)
                .pointerInput(Unit) {
                    detectTapGestures { offset -> if (size.width > 0) latestSeekTo(offset.x / size.width) }
                },
            contentAlignment = Alignment.CenterStart
        ) {
            val w = maxWidth
            ProgressBar(fraction, Modifier.fillMaxWidth(), color = Tv.Accent, height = if (focused) 6.dp else 4.dp)
            if (focused) {
                Box(Modifier.offset(x = w * fraction.coerceIn(0f, 1f) - 7.dp).size(14.dp).clip(CircleShape).background(Color.White))
            }
            preview?.let { ScrubBubble(it, w) }
        }
    }
}

/** What the seek bar shows above the point it is about to jump to: a thumbnail when Jellyfin has one, and the time. */
private class ScrubPreview(val fraction: Float, val label: String, val image: ImageBitmap?)

@Composable
private fun BoxScope.ScrubBubble(preview: ScrubPreview, barWidth: Dp) {
    val thumbWidth = 192.dp
    val x = (barWidth - thumbWidth) * preview.fraction.coerceIn(0f, 1f)
    Column(
        Modifier.align(Alignment.CenterStart).offset(x = x, y = (-(108 + 30)).dp).width(thumbWidth),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.size(thumbWidth, 108.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xE6101218)),
            contentAlignment = Alignment.Center
        ) {
            preview.image?.let { Image(bitmap = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        }
        Spacer(Modifier.height(4.dp))
        Text(preview.label, style = TvType.Caption, color = Tv.Ink2)
    }
}

private fun sideSubtitleId(index: Int) = "side-$index"

/** What the player loads for a [plan], with the subtitles that are kept outside the video. */
private fun titleMediaItem(plan: TitlePlan, request: TitleRequest, jellyfin: JellyfinClient?, itemId: String): MediaItem {
    val side = if (jellyfin == null || request.noSideSubtitles) emptyList() else plan.sideSubtitles.map { track ->
        MediaItem.SubtitleConfiguration.Builder(
            android.net.Uri.parse(jellyfin.subtitleUrl(itemId, plan.mediaSourceId, track.index))
        )
            .setId(sideSubtitleId(track.index))
            .setMimeType(MimeTypes.TEXT_VTT)
            .setLanguage(track.language)
            .setLabel(track.label)
            .setSelectionFlags(
                (if (track.isDefault) C.SELECTION_FLAG_DEFAULT else 0) or (if (track.isForced) C.SELECTION_FLAG_FORCED else 0)
            )
            .build()
    }
    return MediaItem.Builder()
        .setUri(plan.url)
        .apply { if (plan.converting) setMimeType(MimeTypes.APPLICATION_M3U8) }
        .setSubtitleConfigurations(side)
        .build()
}

/**
 * Applies the viewer's subtitle size and background to the picture's subtitles. Styling inside the
 * file is turned off, so the viewer's choice is what shows.
 */
private fun applySubtitleStyle(view: PlayerView, style: SubtitleStyle) {
    val sub = view.subtitleView ?: return
    sub.setApplyEmbeddedStyles(false)
    sub.setApplyEmbeddedFontSizes(false)
    sub.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * style.size.scale)
    sub.setStyle(
        when (style.look) {
            SubtitleLook.Outline -> CaptionStyleCompat(
                android.graphics.Color.WHITE,
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                android.graphics.Color.BLACK,
                null
            )
            SubtitleLook.Box -> CaptionStyleCompat(
                android.graphics.Color.WHITE,
                0xCC000000.toInt(),
                android.graphics.Color.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_NONE,
                android.graphics.Color.BLACK,
                null
            )
        }
    )
}
