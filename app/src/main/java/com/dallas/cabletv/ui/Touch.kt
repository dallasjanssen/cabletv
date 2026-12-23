package com.dallas.cabletv.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * True when the app is used by touch, on a phone or tablet. A TV never sets it, so anything behind
 * it leaves the TV's layout, focus and remote keys as they are.
 */
val LocalTouch = staticCompositionLocalOf { false }

/** Returns to My TVs from Watch on this phone. Null on a TV, which has no My TVs. */
val LocalOpenMyTvs = staticCompositionLocalOf<(() -> Unit)?> { null }

/** The least height for anything meant to be tapped. */
val TouchTarget = 48.dp

/** [tv] on a TV, and at least a comfortable finger height on a phone. */
@Composable
fun tapHeight(tv: Dp): Dp = if (LocalTouch.current) maxOf(tv, TouchTarget) else tv

/** The space a tabbed screen leaves at its top. The TV's tabs sit there; a phone has them at the bottom or side. */
@Composable
fun underTabs(tv: Dp): Dp = if (LocalTouch.current) 12.dp else tv

/** The activity behind this context, or null. */
tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/**
 * Hides the status and navigation bars while a picture fills a phone held sideways. A swipe from the
 * edge brings them back for a moment. They return when this leaves the screen or the phone turns upright.
 */
@Composable
fun FullScreenWhenSideways() {
    if (!LocalTouch.current) return
    val sideways = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val window = LocalContext.current.activity()?.window ?: return
    DisposableEffect(window, sideways) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        if (sideways) {
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { bars.show(WindowInsetsCompat.Type.systemBars()) }
    }
}
