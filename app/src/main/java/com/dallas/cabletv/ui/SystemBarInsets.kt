package com.dallas.cabletv.ui

import android.graphics.Color as AndroidColor
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Phones only. From target SDK 35, Android 15 draws every app edge to edge, under the status and
 * navigation bars. This turns the same behavior on for older phones too, with light bar icons over
 * the dark background, so every Android version looks alike. A TV has no system bars and is left alone.
 */
fun ComponentActivity.edgeToEdgeOnPhone(phone: Boolean) {
    if (!phone) return
    enableEdgeToEdge(
        statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
    )
}

/**
 * Keeps [content] clear of the system bars, a display cutout and the keyboard on a phone, and paints
 * the app background behind the bars. On a TV the insets are zero, so it only adds the background.
 * Insets used here are consumed, so padding for the same insets further down has no extra effect.
 */
@Composable
fun SafeDrawingBox(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(Tv.Bg).windowInsetsPadding(WindowInsets.safeDrawing)) {
        content()
    }
}
