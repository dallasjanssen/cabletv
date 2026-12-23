package com.dallas.cabletv.ui.companion

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dallas.cabletv.data.companion.client.DiscoveredTv
import com.dallas.cabletv.data.companion.client.PairedTv
import com.dallas.cabletv.ui.Tv
import com.dallas.cabletv.ui.TvIcons
import com.dallas.cabletv.ui.TvType

/**
 * My TVs: watching on this phone, the TVs it has paired with and which are on the network now, the TVs
 * found that are not paired yet, and, more quietly, syncing and adding a TV by address. Discovery runs
 * while this screen is showing.
 */
@Composable
fun MyTvsScreen(
    model: CompanionModel,
    onOpenTv: (String) -> Unit,
    onSync: () -> Unit,
    onWatchOnPhone: () -> Unit
) {
    DisposableEffect(model) {
        model.startDiscovery()
        onDispose { model.stopDiscovery() }
    }
    val paired by model.tvs.collectAsState()
    val found by model.found.collectAsState()
    val notice by model.notice.collectAsState()
    val onlineIds = found.map { it.id }.toSet()
    val unpaired = found.filter { f -> paired.none { it.id == f.id } }

    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<PairedTv?>(null) }

    Box(Modifier.fillMaxSize()) {
        // One column on an upright phone, two when it is held sideways.
        LazyVerticalGrid(
            GridCells.Adaptive(320.dp),
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            wide { Text("My TVs", style = TvType.Hero, color = Tv.Ink) }
            wide { WatchHere(onWatchOnPhone) }
            if (paired.isEmpty()) {
                wide {
                    SectionCard("No TVs yet") {
                        Text(
                            "Open Cable TV on your TV. It will show up below, and you can pair it here.",
                            style = TvType.Body,
                            color = Tv.Ink2
                        )
                    }
                }
            } else {
                items(paired, key = { "paired:" + it.id }) { tv ->
                    PairedTvCard(
                        tv = tv,
                        online = tv.id in onlineIds,
                        onOpen = { onOpenTv(tv.id) },
                        onRemove = { removing = tv }
                    )
                }
            }

            wide {
                Text("Found on your network", style = TvType.Section, color = Tv.Ink, modifier = Modifier.padding(top = 8.dp))
            }
            if (unpaired.isEmpty()) {
                wide {
                    Text(
                        if (found.isEmpty()) "Looking for TVs with Cable TV open." else "No other TVs found.",
                        style = TvType.Body,
                        color = Tv.Ink3
                    )
                }
            } else {
                items(unpaired, key = { "found:" + it.id }) { tv ->
                    FoundTvRow(tv) { model.startPairing(tv.host, tv.port, tv.name, repairId = null) }
                }
            }

            wide {
                Column(Modifier.padding(top = 8.dp)) {
                    QuietRow(
                        TvIcons.Swap,
                        "Sync",
                        if (paired.isEmpty()) "Pair a TV first." else "Copy logins, favorites and more between a TV and this phone, or another TV.",
                        enabled = paired.isNotEmpty(),
                        onClick = onSync
                    )
                    QuietRow(TvIcons.Plus, "Add by address", "For a TV that does not show up here.", onClick = { adding = true })
                }
            }
        }
        BriefNotice(notice, onGone = { model.clearNotice() }, modifier = Modifier.align(Alignment.BottomCenter))
    }

    if (adding) {
        AddByAddressDialog(
            onAdd = { host, port ->
                val problem = model.addByAddress(host, port)
                if (problem == null) adding = false
                problem
            },
            onDismiss = { adding = false }
        )
    }

    removing?.let { tv ->
        MessageDialog(
            title = "Remove ${tv.name}?",
            message = "This phone will forget it. The TV keeps this phone in its own list until you remove it there.",
            confirmLabel = "Remove",
            onConfirm = {
                model.remove(tv)
                removing = null
            },
            onDismiss = { removing = null },
            dismissLabel = "Keep"
        )
    }
}

/** An item across the full width. */
private fun LazyGridScope.wide(content: @Composable () -> Unit) = item(span = { GridItemSpan(maxLineSpan) }) { content() }

@Composable
private fun WatchHere(onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Tv.Accent)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(TvIcons.Play, contentDescription = null, tint = Tv.FocusInk, modifier = Modifier.size(24.dp))
        Text("Watch on this phone", style = TvType.Title, color = Tv.FocusInk)
    }
}

/** A paired TV. Tapping it opens its remote. Remove is in the menu behind the dots, away from that tap. */
@Composable
private fun PairedTvCard(tv: PairedTv, online: Boolean, onOpen: () -> Unit, onRemove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 96.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Tv.Surface)
            .clickable(onClick = onOpen)
            .padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(Modifier.size(60.dp).clip(RoundedCornerShape(14.dp)).background(Tv.Surface3), contentAlignment = Alignment.Center) {
            Icon(TvIcons.Tv, contentDescription = null, tint = if (online) Tv.Accent else Tv.Ink3, modifier = Modifier.size(30.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(tv.name, style = TvType.Title, color = Tv.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OnlineDot(online)
                Text(
                    if (online) "On the network" else "Cable TV is closed or the TV is off",
                    style = TvType.Small,
                    color = if (online) Tv.Ok else Tv.Ink3
                )
            }
        }
        Box {
            IconTap(TvIcons.More, "More for ${tv.name}", onClick = { menu = true }, tint = Tv.Ink2)
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = Tv.Surface3) {
                DropdownMenuItem(
                    text = { Text("Remove", style = TvType.Body, color = Tv.Ink) },
                    onClick = {
                        menu = false
                        onRemove()
                    }
                )
            }
        }
    }
}

/** A quieter choice at the end of the screen. */
@Composable
private fun QuietRow(icon: ImageVector, title: String, note: String, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(icon, contentDescription = null, tint = if (enabled) Tv.Ink2 else Tv.Ink3, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = TvType.BodyStrong, color = if (enabled) Tv.Ink else Tv.Ink3)
            Text(note, style = TvType.Small, color = Tv.Ink3)
        }
    }
}

@Composable
private fun FoundTvRow(tv: DiscoveredTv, onPair: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Tv.Surface)
            .padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OnlineDot(true)
        Column(Modifier.weight(1f)) {
            Text(tv.name, style = TvType.Title, color = Tv.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (tv.needsNewerApp) "Update this app to pair" else "Not paired yet",
                style = TvType.Small,
                color = Tv.Ink3
            )
        }
        PrimaryButton("Pair", onClick = onPair, enabled = !tv.needsNewerApp)
    }
}

/** Asks for a TV's IP address and port. [onAdd] returns a sentence to show when the address will not do. */
@Composable
private fun AddByAddressDialog(onAdd: (host: String, port: String) -> String?, onDismiss: () -> Unit) {
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    fun submit() {
        problem = onAdd(host, port)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Tv.Surface2,
        titleContentColor = Tv.Ink,
        textContentColor = Tv.Ink2,
        title = { Text("Add by address", style = TvType.Title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Use this when your network hides TVs from this phone. Cable TV must be open on the TV.",
                    style = TvType.Body,
                    color = Tv.Ink2
                )
                LabeledField(
                    "IP address",
                    host,
                    { host = it },
                    modifier = Modifier.focusRequester(focus),
                    placeholder = "192.168.1.20",
                    imeAction = ImeAction.Next
                )
                LabeledField(
                    "Port",
                    port,
                    { port = it.filter(Char::isDigit).take(5) },
                    keyboardType = KeyboardType.Number,
                    placeholder = "8766",
                    imeAction = ImeAction.Done,
                    onImeAction = { submit() }
                )
                problem?.let { MessageLine(it, error = true) }
            }
        },
        confirmButton = { QuietButton("Pair", onClick = { submit() }) },
        dismissButton = { QuietButton("Cancel", onClick = onDismiss) }
    )
}
