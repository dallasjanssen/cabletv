package com.dallas.cabletv.ui.companion

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.dallas.cabletv.data.companion.client.PairedTv
import com.dallas.cabletv.data.companion.client.SessionStatus
import com.dallas.cabletv.ui.StatusChip
import com.dallas.cabletv.ui.Tv
import com.dallas.cabletv.ui.TvIcons
import com.dallas.cabletv.ui.TvType

/** The pages of one TV's screen, in the order the bar shows them. */
internal enum class TvPage(val label: String, val icon: ImageVector) {
    REMOTE("Remote", TvIcons.Remote),
    GUIDE("Guide", TvIcons.Guide),
    SEARCH("Search", TvIcons.Search),
    LIBRARY("Library", TvIcons.Film),
    MORE("More", TvIcons.Settings)
}

/**
 * One TV's screen: the remote, the guide, search, the library, and its settings under More. The
 * connection lives while this screen is open. Back goes to My TVs.
 */
@Composable
fun TvScreen(model: CompanionModel, tvId: String, onBack: () -> Unit) {
    val tvs by model.tvs.collectAsState()
    val tv = tvs.firstOrNull { it.id == tvId }
    if (tv == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val m = remember(tvId) { TvScreenModel(tvId, model) }
    DisposableEffect(m) {
        m.start()
        onDispose { m.stop() }
    }
    val status by m.status.collectAsState()
    var reach by remember(m) { mutableStateOf(Reach.CONNECTING) }
    LaunchedEffect(m) { m.status.collect { reach = nextReach(reach, it) } }

    // The app can open straight on this screen, so a TV that is not answering is looked for here too.
    // When it turns up at a new address, the connection tries it there.
    if (reach != Reach.ONLINE) {
        DisposableEffect(model) {
            model.startDiscovery()
            onDispose { model.stopDiscovery() }
        }
    }

    var page by rememberSaveable { mutableStateOf(TvPage.REMOTE) }
    // A page opened from Remote or More. It takes over the title bar, and Back returns from it.
    var allFavorites by rememberSaveable { mutableStateOf(false) }
    var settingsPage by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    fun closeInner() {
        if (page == TvPage.REMOTE) allFavorites = false else settingsPage = null
    }
    val innerTitle = when (page) {
        TvPage.REMOTE -> if (allFavorites) "Favorites" else null
        TvPage.MORE -> settingsPage?.title
        else -> null
    }
    BackHandler(enabled = innerTitle != null) { closeInner() }
    val message by m.message.collectAsState()

    // Tapping the page already open goes back to its start.
    TvPageBars(page, onPage = { if (it == page) closeInner() else page = it }) {
        Column(Modifier.fillMaxSize()) {
            BackBar(innerTitle ?: tv.name, onBack = { if (innerTitle != null) closeInner() else onBack() }) {
                when (reach) {
                    Reach.ONLINE -> StatusChip("Connected", true)
                    Reach.CONNECTING -> StatusChip("Connecting", false)
                    Reach.OFFLINE -> StatusChip("Not connected", false)
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val s = status
                if (s is SessionStatus.IdentityChanged || s is SessionStatus.NotPaired) {
                    PairAgain(
                        if (s is SessionStatus.IdentityChanged) s.message else "This TV does not know this phone. Pair it again."
                    ) { model.startPairing(tv.host, tv.port, tv.name, repairId = tv.id) }
                } else {
                    PageBody(page) {
                        when (page) {
                            TvPage.REMOTE -> RemoteTab(m, tv, reach, allFavorites, onAllFavorites = { allFavorites = true })
                            TvPage.GUIDE -> GuideTab(m, reach)
                            TvPage.SEARCH -> SearchTab(m, reach)
                            TvPage.LIBRARY -> LibraryTab(m, reach)
                            TvPage.MORE -> SettingsTab(m, reach, settingsPage, onOpen = { settingsPage = it })
                        }
                    }
                }
                BriefNotice(message, onGone = { m.clearMessage() }, modifier = Modifier.align(Alignment.BottomCenter))
            }
        }
    }

    PowerPairingDialogs(m, tv)
}

/** The page being shown. Each one keeps its scroll place and typing while another is up. */
@Composable
private fun PageBody(page: TvPage, content: @Composable () -> Unit) {
    val kept = rememberSaveableStateHolder()
    kept.SaveableStateProvider(page.name) { content() }
}

@Composable
private fun PairAgain(text: String, onPair: () -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
        SectionCard("Pair again") {
            MessageLine(text, error = true)
            PrimaryButton("Pair again", onClick = onPair, modifier = Modifier.fillMaxWidth())
        }
    }
}

/**
 * [content] with the page bar: along the bottom on an upright phone, down the left side on one held
 * sideways, where height is short. The bottom bar gives way to the keyboard.
 */
@Composable
internal fun TvPageBars(page: TvPage, onPage: (TvPage) -> Unit, content: @Composable () -> Unit) {
    val latest by rememberUpdatedState(content)
    // Turning the phone moves the page to the other layout with everything in it kept.
    val body = remember { movableContentOf<Modifier> { space -> Box(space) { latest() } } }

    @Composable
    fun Items(item: Modifier) {
        TvPage.entries.forEach { p -> PageItem(p, p == page, item) { onPage(p) } }
    }

    val keyboard = WindowInsets.ime
    val density = LocalDensity.current
    val typing by remember(keyboard, density) { derivedStateOf { keyboard.getBottom(density) > 0 } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // The keyboard takes height away, so the sides are not compared while it is up.
        val sideways = maxWidth > 600.dp || (!typing && maxWidth > maxHeight)
        if (sideways) {
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.width(76.dp).fillMaxHeight().background(Tv.Surface).verticalScroll(rememberScrollState())) {
                    Items(Modifier.fillMaxWidth().height(60.dp))
                }
                body(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                body(Modifier.weight(1f).fillMaxWidth())
                if (!typing) {
                    Row(Modifier.fillMaxWidth().background(Tv.Surface)) { Items(Modifier.weight(1f).height(60.dp)) }
                }
            }
        }
    }
}

@Composable
private fun PageItem(page: TvPage, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val color = if (selected) Tv.Accent else Tv.Ink2
    Column(
        modifier.selectable(selected = selected, role = Role.Tab, onClick = onClick),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(page.icon, contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(3.dp))
        Text(page.label, style = TvType.CaptionStrong, color = color, maxLines = 1)
    }
}

/** The dialogs for pairing the TV's own remote: connecting, the code, and a failure. */
@Composable
private fun PowerPairingDialogs(m: TvScreenModel, tv: PairedTv) {
    val atvUi by m.atvPairUi.collectAsState()
    when (val ui = atvUi) {
        null -> Unit
        is AtvPairUi.Connecting -> MessageDialog(
            title = "Power and volume",
            message = "Connecting to ${tv.name}. A code will appear on the TV.",
            confirmLabel = "Cancel",
            onConfirm = { m.cancelAtvPairing() },
            onDismiss = { m.cancelAtvPairing() },
            dismissLabel = null
        )
        is AtvPairUi.EnterCode -> CodeDialog(
            title = "Power and volume",
            message = "Type the 6 character code shown on the TV.",
            length = 6,
            hex = true,
            error = ui.error,
            busy = ui.busy,
            onConfirm = { m.submitAtvCode(it) },
            onDismiss = { m.cancelAtvPairing() }
        )
        is AtvPairUi.Failed -> MessageDialog(
            title = "Power and volume",
            message = ui.message,
            confirmLabel = "Try again",
            onConfirm = { m.startAtvPairing() },
            onDismiss = { m.cancelAtvPairing() }
        )
    }
}
