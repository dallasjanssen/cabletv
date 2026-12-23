package com.dallas.cabletv.ui.companion

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.dallas.cabletv.BuildConfig
import com.dallas.cabletv.data.AppUpdater
import com.dallas.cabletv.ui.Tv
import com.dallas.cabletv.ui.TvType

/**
 * Shown when a newer build is out: when the phone app opens, with Install now and Later, or, with
 * [beforeWatch], before the phone starts watching. Then the person can install it first, watch the
 * current build, or stay on My TVs.
 */
@Composable
fun UpdateOfferDialog(
    release: AppUpdater.Release,
    beforeWatch: Boolean,
    busy: Boolean,
    note: String?,
    onInstall: () -> Unit,
    onWatch: () -> Unit,
    onLater: () -> Unit,
    onCancel: () -> Unit
) {
    Dialog(onDismissRequest = { if (!busy) { if (beforeWatch) onCancel() else onLater() } }) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Tv.Surface)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("A newer build is out", style = TvType.Section, color = Tv.Ink)
            Text(
                if (beforeWatch) {
                    "Build ${release.versionCode} is ready. Install it before you watch, or watch the build you have now."
                } else {
                    "Build ${release.versionCode} is ready. You have build ${BuildConfig.VERSION_CODE}."
                },
                style = TvType.Body,
                color = Tv.Ink2
            )
            note?.let { MessageLine(it, error = true) }
            PrimaryButton(
                if (busy) "Downloading..." else if (beforeWatch) "Install and then watch" else "Install now",
                onClick = onInstall,
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy
            )
            if (beforeWatch) {
                SecondaryButton("Watch this build", onClick = onWatch, modifier = Modifier.fillMaxWidth(), enabled = !busy)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuietButton("Cancel", onClick = onCancel, enabled = !busy)
                }
            } else {
                SecondaryButton("Later", onClick = onLater, modifier = Modifier.fillMaxWidth(), enabled = !busy)
            }
        }
    }
}
