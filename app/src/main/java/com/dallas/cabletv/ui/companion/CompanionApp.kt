package com.dallas.cabletv.ui.companion

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import com.dallas.cabletv.BuildConfig
import com.dallas.cabletv.data.AppUpdater
import com.dallas.cabletv.data.UPDATE_RECHECK_MS
import com.dallas.cabletv.data.UpdateSnooze
import com.dallas.cabletv.data.friendlyError
import com.dallas.cabletv.ui.Tv

private const val ROUTE_TVS = "tvs"
private const val ROUTE_SYNC = "sync"
private const val ROUTE_TV_PREFIX = "tv:"

/**
 * The phone app: My TVs, a TV's screen, and Sync. [onWatchOnPhone] switches to the existing Cable
 * TV app in the same activity. With [openLastTv], for a fresh start of the app, it opens on the TV that
 * was open last. [volumeKeys] lets the Remote tab use the phone's volume buttons. Dialogs for pairing
 * and PINs sit above every screen.
 */
@Composable
fun CompanionApp(openLastTv: Boolean = false, volumeKeys: VolumeKeys? = null, onWatchOnPhone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val model = remember { CompanionModel(context, scope) }
    DisposableEffect(model) { onDispose { model.close() } }
    val lastTv = remember { LastTv(context) }
    var route by rememberSaveable {
        mutableStateOf(tvToOpen(openLastTv, lastTv.id, model.tvs.value.map { it.id })?.let { ROUTE_TV_PREFIX + it } ?: ROUTE_TVS)
    }

    BackHandler(enabled = route != ROUTE_TVS) { route = ROUTE_TVS }

    // Each time the app comes on screen, at most once an hour, it looks for a newer build and offers it.
    // Watch waits for a check that is still going. A slow or failed one resolves to "no build" within
    // a few seconds, so it never blocks watching.
    var updateCheck by remember { mutableStateOf<Deferred<AppUpdater.Release?>?>(null) }
    var updateCheckedAt by remember { mutableLongStateOf(0L) }
    var checkingUpdate by remember { mutableStateOf(false) }
    var offeredUpdate by remember { mutableStateOf<AppUpdater.Release?>(null) }
    // True when the offer came up because the person chose Watch on this phone.
    var offerBeforeWatch by remember { mutableStateOf(false) }
    var installing by remember { mutableStateOf(false) }
    var updateNote by remember { mutableStateOf<String?>(null) }

    fun offer(release: AppUpdater.Release, beforeWatch: Boolean) {
        if (installing) return
        updateNote = null
        offerBeforeWatch = beforeWatch
        offeredUpdate = release
    }

    fun putOffUpdate() {
        UpdateSnooze.shared.later(updateCheckedAt)
        offeredUpdate = null
    }

    fun lookForUpdate() {
        // A debug build is signed with another key, so there is nothing to offer it.
        if (BuildConfig.DEBUG) return
        updateCheckedAt = SystemClock.elapsedRealtime()
        val check = scope.async(Dispatchers.IO) {
            runCatching { AppUpdater.latest(BuildConfig.VERSION_CODE, callTimeoutSeconds = UPDATE_CHECK_SECONDS) }.getOrNull()
        }
        updateCheck = check
        scope.launch {
            val found = check.await() ?: return@launch
            // When Watch is waiting for this check, it makes the offer itself.
            if (!checkingUpdate && !UpdateSnooze.shared.active(SystemClock.elapsedRealtime())) offer(found, beforeWatch = false)
        }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        // The first check runs at launch, because the observer is told the app has already started.
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START &&
                (updateCheckedAt == 0L || SystemClock.elapsedRealtime() - updateCheckedAt >= UPDATE_RECHECK_MS)
            ) {
                lookForUpdate()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    fun checkThenWatch() {
        if (checkingUpdate) return
        checkingUpdate = true
        scope.launch {
            // Usually the check is already done and this returns at once.
            val found = withTimeoutOrNull(UPDATE_CHECK_SECONDS * 1000) { updateCheck?.await() }
            checkingUpdate = false
            if (found == null || UpdateSnooze.shared.active(SystemClock.elapsedRealtime())) onWatchOnPhone() else offer(found, beforeWatch = true)
        }
    }

    // The build waiting for Android's permission page, and a count of the returns from that page.
    var askedToInstall by remember { mutableStateOf<AppUpdater.Release?>(null) }
    var installReturns by remember { mutableIntStateOf(0) }
    val allowInstalls = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { installReturns++ }

    fun installOffered(release: AppUpdater.Release) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            // Android asks once whether this app may install. Its page for that opens, and the download
            // starts when the person comes back having allowed it.
            val page = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            askedToInstall = release
            try {
                allowInstalls.launch(page)
            } catch (e: ActivityNotFoundException) {
                askedToInstall = null
                updateNote = "Allow installs from Cable TV in Android settings, then tap Install again."
            }
            return
        }
        installing = true
        updateNote = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { AppUpdater.download(release, File(context.cacheDir, "updates")) }
            }
            result
                .onSuccess { apk ->
                    runCatching { AppUpdater.install(context, apk) }
                        .onSuccess { offeredUpdate = null }
                        .onFailure { updateNote = it.message ?: "The installer did not open." }
                }
                .onFailure { updateNote = "The download did not finish. ${friendlyError(it)}" }
            installing = false
        }
    }

    LaunchedEffect(installReturns) {
        val release = askedToInstall ?: return@LaunchedEffect
        askedToInstall = null
        if (context.packageManager.canRequestPackageInstalls()) {
            installOffered(release)
        } else {
            updateNote = "Android does not allow installs from Cable TV yet. Tap Install to change that."
        }
    }

    CompositionLocalProvider(LocalVolumeKeys provides volumeKeys) {
        Box(Modifier.fillMaxSize().background(Tv.Bg).systemBarsPadding().imePadding()) {
            when {
                route == ROUTE_SYNC -> SyncScreen(model, onBack = { route = ROUTE_TVS })
                route.startsWith(ROUTE_TV_PREFIX) -> TvScreen(
                    model,
                    tvId = route.removePrefix(ROUTE_TV_PREFIX),
                    onBack = { route = ROUTE_TVS }
                )
                else -> MyTvsScreen(
                    model,
                    onOpenTv = {
                        lastTv.id = it
                        route = ROUTE_TV_PREFIX + it
                    },
                    onSync = { route = ROUTE_SYNC },
                    onWatchOnPhone = { checkThenWatch() }
                )
            }
        }
    }

    val review by model.syncReview.collectAsState()
    val pairUi by model.pairUi.collectAsState()
    val pinPrompt by model.pinPrompt.collectAsState()
    // The offer waits while pairing, a PIN or a sync review is on screen.
    offeredUpdate?.takeIf { review == null && pairUi == null && pinPrompt == null }?.let { release ->
        UpdateOfferDialog(
            release = release,
            beforeWatch = offerBeforeWatch,
            busy = installing,
            note = updateNote,
            onInstall = { installOffered(release) },
            onWatch = { putOffUpdate(); onWatchOnPhone() },
            onLater = { putOffUpdate() },
            onCancel = { offeredUpdate = null }
        )
    }
    PairingDialogs(model)
    PinDialog(model)
    review?.let { SyncReviewDialog(model, it) }
}

/** The dialogs for pairing a TV: connecting, the code, and a failure. */
@Composable
private fun PairingDialogs(model: CompanionModel) {
    val ui by model.pairUi.collectAsState()
    when (val state = ui) {
        null -> Unit
        is PairUi.Connecting -> MessageDialog(
            title = "Pairing with ${state.tvName}",
            message = "Connecting. A code will appear on the TV.",
            confirmLabel = "Cancel",
            onConfirm = { model.cancelPairing() },
            onDismiss = { model.cancelPairing() },
            dismissLabel = null
        )
        is PairUi.EnterCode -> key(state.error) {
            CodeDialog(
                title = "Pair with ${state.tvName}",
                message = "Type the 6 digit code shown on the TV.",
                length = 6,
                error = state.error,
                busy = state.busy,
                confirmLabel = "Pair",
                onConfirm = { model.submitPairingCode(it) },
                onDismiss = { model.cancelPairing() }
            )
        }
        is PairUi.Failed -> MessageDialog(
            title = "Could not pair",
            message = state.message,
            confirmLabel = "Try again",
            onConfirm = { model.retryPairing() },
            onDismiss = { model.cancelPairing() }
        )
    }
}

/** The PIN dialog, shown whenever a TV with a parental PIN asks for it. */
@Composable
private fun PinDialog(model: CompanionModel) {
    val prompt by model.pinPrompt.collectAsState()
    val p = prompt ?: return
    key(p) {
        CodeDialog(
            title = "${p.tvName} PIN",
            message = if (p.wasWrong) "That PIN did not match. Try again." else "Type the 4 digit parental PIN for this TV.",
            length = 4,
            secret = true,
            confirmLabel = "Continue",
            onConfirm = { p.answer.complete(it) },
            onDismiss = { p.answer.complete(null) }
        )
    }
}

/** How long the check before Watch on this phone may take. Past this it is skipped and watching starts. */
private const val UPDATE_CHECK_SECONDS = 8L
