package com.dallas.cabletv.ui

import android.os.Build
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.dallas.cabletv.data.cleanDisplayName
import com.dallas.cabletv.data.LiveChannel
import com.dallas.cabletv.data.Program
import com.dallas.cabletv.data.VodItem

/**
 * Decides which movie and show artwork is blurred. CableApp provides it from the parental lock
 * state, so the tiles, the details hero and the search results need no extra parameters.
 */
val LocalArtBlur = compositionLocalOf<(VodItem) -> Boolean> { { false } }

/**
 * Blurs a picture when [blurred] is true. Blur needs Android 12 (API 31) or later, so a dark
 * scrim also covers the picture, which keeps it hidden on older TVs.
 */
fun Modifier.artBlur(blurred: Boolean): Modifier {
    if (!blurred) return this
    val scrim = if (Build.VERSION.SDK_INT >= 31) 0.35f else 0.85f
    val layered = if (Build.VERSION.SDK_INT >= 31) blur(ART_BLUR_RADIUS) else this
    return layered.drawWithContent {
        drawContent()
        drawRect(Color.Black.copy(alpha = scrim))
    }
}

private val ART_BLUR_RADIUS = 24.dp

/** Buttons side by side. On a phone, ones that do not fit move to the next line. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ButtonRow(content: @Composable () -> Unit) {
    if (LocalTouch.current) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
}

/** A titled horizontal row of cards, as used on Home, Movies and Shows, and Search. */
@Composable
fun Shelf(title: String, side: Dp, modifier: Modifier = Modifier, content: LazyListScope.() -> Unit) {
    Shelf(title, side, rememberLazyListState(), modifier, content)
}

/** A shelf whose scroll position is kept by the caller, so it survives leaving the screen. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Shelf(title: String, side: Dp, state: LazyListState, modifier: Modifier = Modifier, content: LazyListScope.() -> Unit) {
    Column(modifier.fillMaxWidth().padding(bottom = 14.dp)) {
        Text(title, style = TvType.Section, modifier = Modifier.padding(horizontal = side))
        CompositionLocalProvider(LocalBringIntoViewSpec provides rememberEdgeSpec(side)) {
            LazyRow(
                state = state,
                contentPadding = PaddingValues(horizontal = side, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) { content() }
        }
    }
}

/**
 * On a phone, makes the text under a card's picture part of the card, so a tap or hold there counts too.
 * A TV has only the picture as the target.
 */
@Composable
private fun Modifier.wholeCard(onClick: () -> Unit, onHold: (() -> Unit)? = null): Modifier {
    if (!LocalTouch.current) return this
    val click by rememberUpdatedState(onClick)
    val hold by rememberUpdatedState(onHold)
    val haptics = LocalHapticFeedback.current
    return pointerInput(Unit) {
        detectTapGestures(
            onLongPress = {
                hold?.let {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    it()
                }
            },
            onTap = { click() }
        )
    }
}

/** A live channel: its logo, number and how far through the current show it is, with the show below. */
@Composable
fun ChannelCard(ch: LiveChannel, now: Program?, favorite: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, onHold: (() -> Unit)? = null) {
    var focused by remember { mutableStateOf(false) }
    // Ticks so the progress line moves while the card stays on screen.
    val clock = rememberNow()
    Column(modifier.width(168.dp).wholeCard(onClick, onHold)) {
        Focusable(
            onClick = onClick,
            modifier = Modifier.size(168.dp, 94.dp),
            look = FocusLook.Ring,
            onFocus = { focused = it },
            onHold = onHold
        ) {
            ChannelLogo(ch, Modifier.fillMaxSize())
            Text(
                ch.number.toString(),
                style = TvType.CaptionStrong,
                color = Color(0xC0FFFFFF),
                modifier = Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 5.dp)
            )
            if (favorite) {
                Icon(TvIcons.StarFilled, contentDescription = "Favorite", tint = Tv.Accent, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(14.dp))
            }
            if (now != null && isOnNow(now, clock)) {
                ProgressBar(
                    progressOf(now, clock),
                    Modifier.align(Alignment.BottomStart).fillMaxWidth(),
                    track = Color(0x59000000),
                    height = 3.dp
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            now?.title ?: ch.name,
            style = TvType.SmallStrong,
            color = if (focused) Color.White else Tv.Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text("${ch.number} · ${ch.name}", style = TvType.Caption, color = Tv.Ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A poster for a movie or show, with its name and year underneath. */
@Composable
fun PosterCard(item: VodItem, onClick: () -> Unit, modifier: Modifier = Modifier, onFocus: ((Boolean) -> Unit)? = null) {
    var focused by remember { mutableStateOf(false) }
    val blurred = LocalArtBlur.current(item)
    Column(modifier.width(104.dp).wholeCard(onClick)) {
        Focusable(
            onClick = onClick,
            modifier = Modifier.size(104.dp, 156.dp),
            shape = RoundedCornerShape(9.dp),
            look = FocusLook.Ring,
            onFocus = {
                focused = it
                onFocus?.invoke(it)
            }
        ) {
            ArtPlaceholder(item.name)
            AsyncImage(
                model = item.posterUrl.takeIf { it.isNotBlank() },
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().artBlur(blurred)
            )
            if (item.played) {
                Icon(
                    TvIcons.Check,
                    contentDescription = "Watched",
                    tint = Color.White,
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(20.dp)
                        .background(Tv.Ok, RoundedCornerShape(10.dp)).padding(3.dp)
                )
            }
            item.progress?.takeIf { it > 0f && !item.played }?.let {
                ProgressBar(it, Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(6.dp), color = Tv.Accent, height = 3.dp)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(cleanDisplayName(item.name), style = TvType.SmallStrong, color = if (focused) Color.White else Tv.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(vodSubtitle(item), style = TvType.Caption, color = Tv.Ink3, maxLines = 1)
    }
}

/** A wide card for something half watched, with a progress line and the time left. */
@Composable
fun ResumeCard(item: VodItem, onClick: () -> Unit, modifier: Modifier = Modifier, onFocus: ((Boolean) -> Unit)? = null) {
    var focused by remember { mutableStateOf(false) }
    val blurred = LocalArtBlur.current(item)
    Column(modifier.width(168.dp).wholeCard(onClick)) {
        Focusable(
            onClick = onClick,
            modifier = Modifier.size(168.dp, 94.dp),
            look = FocusLook.Ring,
            onFocus = {
                focused = it
                onFocus?.invoke(it)
            }
        ) {
            ArtPlaceholder(item.seriesName ?: item.name, bottomPadding = 18.dp)
            AsyncImage(
                model = (if (item.type == "Episode") item.posterUrl else item.backdropUrl ?: item.posterUrl).takeIf { it.isNotBlank() },
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().artBlur(blurred)
            )
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color(0xB3000000))))
            ProgressBar(
                item.progress ?: 0f,
                Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 9.dp, vertical = 7.dp),
                color = Tv.Accent,
                track = Color(0x40FFFFFF),
                height = 3.dp
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(cleanDisplayName(item.seriesName ?: item.name), style = TvType.SmallStrong, color = if (focused) Color.White else Tv.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(resumeSubtitle(item), style = TvType.Caption, color = Tv.Ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A soft colored tile with the title, shown while a picture loads or when there is none. */
@Composable
fun ArtPlaceholder(title: String, bottomPadding: Dp = 8.dp) {
    val hue = remember(title) { hueOf(title) }
    Box(
        Modifier.fillMaxSize().background(
            Brush.linearGradient(listOf(Color.hsl(hue, 0.4f, 0.26f), Color.hsl((hue + 40f) % 360f, 0.4f, 0.09f)))
        ),
        contentAlignment = Alignment.BottomStart
    ) {
        Text(
            title,
            style = TvType.CaptionStrong,
            color = Color(0xE6FFFFFF),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = bottomPadding)
        )
    }
}

/** "S2 E4" for episodes. */
fun episodeLabel(item: VodItem): String? =
    if (item.season != null && item.episode != null) "S${item.season} E${item.episode}" else null

/** The second line under a poster: the year, or that it is a series. */
fun vodSubtitle(item: VodItem): String = when (item.type) {
    "Series" -> listOfNotNull("Series", item.year?.toString()).joinToString(" · ")
    "Episode" -> listOfNotNull(episodeLabel(item), item.seriesName).joinToString(" · ")
    else -> item.year?.toString() ?: "Movie"
}

/** The second line under a half-watched card, for example "S2 E4 · 18 min left". */
fun resumeSubtitle(item: VodItem): String {
    val left = if (item.runtimeMinutes != null && item.progress != null) {
        "${minutesText(((1f - item.progress) * item.runtimeMinutes).toLong().coerceAtLeast(1))} left"
    } else {
        null
    }
    // The series is already the card's title, so the episode's own name is only a fallback for when it has no number.
    val ep = episodeLabel(item) ?: item.name.takeIf { item.seriesName != null }
    return listOfNotNull(ep, left).joinToString(" · ").ifBlank { "Resume" }
}
