package com.dallas.cabletv.ui.companion

import com.dallas.cabletv.data.atvremote.AtvRemoteException
import com.dallas.cabletv.data.companion.client.AtvController
import com.dallas.cabletv.data.companion.client.AtvPairingFlow
import com.dallas.cabletv.data.companion.client.CompanionException
import com.dallas.cabletv.data.companion.client.CompanionRequests
import com.dallas.cabletv.data.companion.client.Favorite
import com.dallas.cabletv.data.companion.client.FavoritesEditor
import com.dallas.cabletv.data.companion.client.KeyRoute
import com.dallas.cabletv.data.companion.client.PairedTv
import com.dallas.cabletv.data.companion.client.PinCancelledException
import com.dallas.cabletv.data.companion.client.RemoteKey
import com.dallas.cabletv.data.companion.client.SavedReply
import com.dallas.cabletv.data.companion.client.SyncChoice
import com.dallas.cabletv.data.companion.client.SessionStatus
import com.dallas.cabletv.data.companion.client.GridPage
import com.dallas.cabletv.data.companion.client.GuideChannel
import com.dallas.cabletv.data.companion.client.LibraryPage
import com.dallas.cabletv.data.companion.client.LineupSummary
import com.dallas.cabletv.data.companion.client.SearchResults
import com.dallas.cabletv.data.companion.client.TitleItem
import com.dallas.cabletv.data.companion.client.TvCopy
import com.dallas.cabletv.data.companion.client.TvDebugLog
import com.dallas.cabletv.data.companion.client.objects
import com.dallas.cabletv.data.companion.client.stringList
import com.dallas.cabletv.data.companion.client.TvSession
import com.dallas.cabletv.data.companion.client.TvSettings
import com.dallas.cabletv.data.companion.client.routeKey
import com.dallas.cabletv.data.companion.client.withPin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Settings as the More page sees them. */
sealed interface SettingsLoad {
    data object Idle : SettingsLoad
    data object Loading : SettingsLoad
    data class Loaded(val settings: TvSettings) : SettingsLoad
    data class Failed(val message: String) : SettingsLoad
}

/** The lineup summary last read from the TV, or the reason it could not be read. */
data class LineupLoad(val summary: LineupSummary? = null, val error: String? = null)

/** What one section's Save button last did. */
data class SectionResult(val busy: Boolean = false, val messages: List<String> = emptyList(), val error: String? = null)

/** The Debug log page's state: the last log the TV sent, and whether a request is running. */
data class DebugLogLoad(val busy: Boolean = false, val log: TvDebugLog? = null, val error: String? = null)

/** A browse tab's state: what the TV last sent, and whether a request is running. */
data class BrowseLoad<T>(val busy: Boolean = false, val data: T? = null, val error: String? = null)

/** The dialog for pairing the Android TV remote (power and volume). */
sealed interface AtvPairUi {
    data object Connecting : AtvPairUi
    data class EnterCode(val error: String? = null, val busy: Boolean = false) : AtvPairUi
    data class Failed(val message: String) : AtvPairUi
}

/**
 * Everything one TV's screen needs while it is open: the connection to the TV, the Android TV
 * remote, favorites, settings and the remote's key presses. [start] opens the connections and
 * [stop] closes them when the screen goes away.
 */
class TvScreenModel(private val tvId: String, private val app: CompanionModel) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val initial: PairedTv = app.store.find(tvId) ?: error("Unknown TV")

    private val session = TvSession(initial, app.connector, app.phoneName, app.appBuild, scope, latest = { tvNow() })
    private val atv = AtvController(scope) { app.store.setAtvPaired(tvId, false) }

    val status: StateFlow<SessionStatus> = session.status
    val state = session.state
    val atvState = atv.state

    private val _message = MutableStateFlow<String?>(null)

    /** What the last tap did, or why it did not work. The screen shows it briefly, then calls [clearMessage]. */
    val message: StateFlow<String?> = _message

    fun clearMessage() {
        _message.value = null
    }

    private val _atvPairUi = MutableStateFlow<AtvPairUi?>(null)
    val atvPairUi: StateFlow<AtvPairUi?> = _atvPairUi
    private var atvPairing: AtvPairingFlow? = null
    private var atvPairJob: Job? = null

    private val _settings = MutableStateFlow<SettingsLoad>(SettingsLoad.Idle)
    val settings: StateFlow<SettingsLoad> = _settings
    private val _sections = MutableStateFlow<Map<String, SectionResult>>(emptyMap())
    val sections: StateFlow<Map<String, SectionResult>> = _sections

    /** What the person typed in Settings and has not saved. A reload from the TV leaves it alone. */
    val drafts = SettingsDrafts()

    /** The TV as stored now, which has the newest address and the Android TV remote flag. */
    private fun tvNow(): PairedTv = app.store.find(tvId) ?: initial

    fun start() {
        session.start()
        scope.launch {
            status.collect { s ->
                if (s is SessionStatus.Online) {
                    loadFavorites()
                    _message.value = null
                }
            }
        }
        scope.launch {
            // Connect the Android TV remote while the person has set it up for this TV.
            app.tvs.collect { list ->
                val tv = list.firstOrNull { it.id == tvId } ?: return@collect
                if (tv.atvPaired) atv.start(tv.host) else atv.stop()
            }
        }
    }

    fun stop() {
        atvPairing?.close()
        session.stop()
        atv.stop()
        scope.cancel()
    }

    // Remote

    /** Sends a key by the route the spec gives: the Android TV remote when connected, else the app. */
    fun press(key: RemoteKey) {
        when (val route = routeKey(key, atvState.value.connected)) {
            is KeyRoute.Atv -> atv.sendKey(route.code)
            is KeyRoute.Cable -> call { session.request(CompanionRequests.key(route.name)) }
            KeyRoute.Unavailable -> Unit
        }
    }

    /** Opens a favorite channel. Through the app when it is open, otherwise through the Android TV remote. */
    fun openChannel(favorite: Favorite) {
        val link = CompanionRequests.channelLink(favorite.id)
        if (status.value !is SessionStatus.Online && atvState.value.connected) {
            atv.openLink(link)
            _message.value = tuningText(favorite.name)
        } else {
            watchChannel(favorite.id, favorite.name)
        }
    }

    private fun tuningText(name: String) = "Tuning the TV to ${name.ifBlank { "this channel" }}."

    /** Starts Cable TV on the TV through the Android TV remote. */
    fun openCableTv() {
        atv.openLink(CompanionRequests.LIVE_LINK)
    }

    private fun call(block: suspend () -> Any?) {
        scope.launch {
            try {
                block()
                _message.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _message.value = app.errorText(e)
            }
        }
    }

    // Favorites

    private val favoritesEditor = FavoritesEditor(scope, { session.request(it) }) { problem ->
        _message.value = problem?.let { app.errorText(it) }
    }

    /** The favorites of every profile on the TV, or null until they load. */
    val favorites: StateFlow<List<Favorite>?> = favoritesEditor.favorites

    /** The channels that are favorites of the profile active on the TV. This is what a star shows, in any list. */
    val favoriteIds: StateFlow<Set<String>> = favoritesEditor.ids

    /** True while the TV is connected and its app can change favorites for a phone. */
    val canEditFavorites: StateFlow<Boolean> =
        status.map { (it as? SessionStatus.Online)?.welcome?.canSetFavorites == true }.stateIn(scope, SharingStarted.Eagerly, false)

    /** Reads the favorites again, for when they may have changed on the TV. */
    fun loadFavorites() = favoritesEditor.reload()

    /**
     * Makes a channel a favorite of the profile active on the TV, or stops it being one. It shows at
     * once, and goes back with a [message] when it did not work.
     */
    fun setFavorite(channelId: String, name: String, on: Boolean, number: Int = 0) {
        val online = status.value as? SessionStatus.Online
        when {
            online == null -> _message.value = "The TV is not connected."
            !online.welcome.canSetFavorites -> _message.value = FavoritesEditor.OLD_TV_TEXT
            else -> favoritesEditor.set(channelId, name, on, number)
        }
    }

    // Android TV remote pairing

    fun startAtvPairing() {
        atvPairJob?.cancel()
        atvPairing?.close()
        val flow = AtvPairingFlow(tvNow().host)
        atvPairing = flow
        _atvPairUi.value = AtvPairUi.Connecting
        atvPairJob = scope.launch {
            try {
                flow.start(app.phoneName)
                _atvPairUi.value = AtvPairUi.EnterCode()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                flow.close()
                _atvPairUi.value = AtvPairUi.Failed(atvPairText(e))
            }
        }
    }

    fun submitAtvCode(code: String) {
        val flow = atvPairing ?: return
        _atvPairUi.value = AtvPairUi.EnterCode(busy = true)
        atvPairJob = scope.launch {
            try {
                flow.finish(code)
                app.store.setAtvPaired(tvId, true)
                _atvPairUi.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: AtvRemoteException) {
                if (e.reason == AtvRemoteException.Reason.BAD_CODE) {
                    _atvPairUi.value = AtvPairUi.EnterCode(error = atvPairText(e))
                } else {
                    flow.close()
                    _atvPairUi.value = AtvPairUi.Failed(atvPairText(e))
                }
            } catch (e: Exception) {
                flow.close()
                _atvPairUi.value = AtvPairUi.Failed(atvPairText(e))
            }
        }
    }

    fun cancelAtvPairing() {
        atvPairJob?.cancel()
        atvPairing?.close()
        atvPairing = null
        _atvPairUi.value = null
    }

    private fun atvPairText(e: Exception): String {
        val name = tvNow().name
        return when ((e as? AtvRemoteException)?.reason) {
            AtvRemoteException.Reason.BAD_CODE -> "That code did not match. Check the TV and try again."
            AtvRemoteException.Reason.UNREACHABLE -> "Can't reach $name. Is the TV on?"
            else -> "Pairing the TV's remote did not finish. Try again."
        }
    }

    // Channel lineup

    private val _lineup = MutableStateFlow(LineupLoad())
    val lineup: StateFlow<LineupLoad> = _lineup

    /** Reads the lineup summary and the build's progress from the TV. */
    fun loadLineup() {
        scope.launch {
            try {
                val reply = withPin(tvId, app.pins, { app.askPin(tvNow().name, it) }) { pin ->
                    session.request(CompanionRequests.getLineup(pin))
                }
                reply.optJSONObject("lineup")?.let { _lineup.value = LineupLoad(summary = LineupSummary.fromJson(it)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: PinCancelledException) {
                _lineup.value = _lineup.value.copy(error = "The lineup needs the TV's PIN.")
            } catch (e: Exception) {
                _lineup.value = _lineup.value.copy(error = app.errorText(e))
            }
        }
    }

    /** Loads the lineup from pasted CSV text. */
    fun putLineupCsv(csv: String) = lineupAction(mapOf(SettingsDrafts.LINEUP_CSV to csv)) { pin -> session.request(CompanionRequests.putLineupCsv(pin, csv)) }

    /** Loads the lineup built into the TV app. */
    fun useBuiltInLineup() = lineupAction { pin -> session.request(CompanionRequests.putLineupBuiltIn(pin)) }

    /** Saves the OpenRouter key and model. A null key keeps the saved one. */
    fun saveOpenRouter(key: String?, model: String?) = lineupAction(drafts.typed(SettingsDrafts.LINEUP_KEY, SettingsDrafts.LINEUP_MODEL)) { pin ->
        session.request(CompanionRequests.putLineupKey(pin, key, model))
    }

    /** Starts the model pass on the TV. Progress comes back through [loadLineup]. */
    fun buildLineup() = lineupAction { pin -> session.request(CompanionRequests.buildLineup(pin)) }

    /** Keeps the lineup polling while the TV builds, and stops when the build ends. */
    suspend fun pollWhileBuilding() {
        while (_lineup.value.summary?.running == true) {
            delay(2_500)
            loadLineup()
        }
    }

    private fun lineupAction(sent: Map<String, String> = emptyMap(), request: suspend (String?) -> JSONObject) {
        setSection("lineup", SectionResult(busy = true))
        scope.launch {
            try {
                val reply = withPin(tvId, app.pins, { app.askPin(tvNow().name, it) }) { pin -> request(pin) }
                reply.optJSONObject("lineup")?.let { _lineup.value = LineupLoad(summary = LineupSummary.fromJson(it)) }
                val messages = reply.stringList("messages").ifEmpty { listOf("Saved.") }
                drafts.saved(sent)
                setSection("lineup", SectionResult(messages = messages))
            } catch (e: CancellationException) {
                throw e
            } catch (e: PinCancelledException) {
                setSection("lineup", SectionResult(error = "Nothing was saved. The TV needs its PIN."))
            } catch (e: Exception) {
                setSection("lineup", SectionResult(error = app.errorText(e)))
            }
        }
    }

    // Copy on this phone

    private val _copy = MutableStateFlow<TvCopy?>(null)
    val copy: StateFlow<TvCopy?> = _copy

    /** Reads the copy this phone has saved for this TV. */
    fun loadCopy() {
        _copy.value = app.copies.saved(tvId)
    }

    /** Exports every section from the TV and keeps it on this phone, replacing any older copy. */
    fun saveCopyToPhone() {
        setSection("copy", SectionResult(busy = true))
        scope.launch {
            try {
                val sections = SyncChoice.ALL.map { it.key }
                val reply = withPin(tvId, app.pins, { app.askPin(tvNow().name, it) }) { pin ->
                    session.request(CompanionRequests.exportSync(pin, sections))
                }
                val data = reply.optJSONObject("data") ?: throw CompanionException(
                    CompanionException.Kind.PROTOCOL, "The TV sent no setup to copy."
                )
                val copy = TvCopy(tvId, tvNow().name, System.currentTimeMillis(), data)
                app.copies.save(copy)
                _copy.value = copy
                setSection("copy", SectionResult(messages = listOf("Copy saved on this phone.")))
            } catch (e: CancellationException) {
                throw e
            } catch (e: PinCancelledException) {
                setSection("copy", SectionResult(error = "Nothing was saved. The TV needs its PIN."))
            } catch (e: Exception) {
                setSection("copy", SectionResult(error = app.errorText(e)))
            }
        }
    }

    /** Sends the saved copy back to the TV. Only the sections in the copy are changed. */
    fun restoreCopyToTv() {
        val saved = _copy.value ?: return setSection("copy", SectionResult(error = "No copy is saved on this phone."))
        setSection("copy", SectionResult(busy = true))
        scope.launch {
            try {
                val sections = saved.data.optJSONObject("sections")?.keys()?.asSequence()?.toList().orEmpty()
                val target = tvNow()
                val messages = app.startSync(saved.data, target, sections, "Restore copy to ${target.name}")
                // Logins and channel settings may have changed, so the More page reloads them.
                _settings.value = SettingsLoad.Idle
                setSection("copy", SectionResult(messages = messages))
            } catch (e: CancellationException) {
                throw e
            } catch (e: PinCancelledException) {
                setSection("copy", SectionResult(error = "Nothing was restored. The TV needs its PIN."))
            } catch (e: Exception) {
                setSection("copy", SectionResult(error = app.errorText(e)))
            }
        }
    }

    /** Removes the copy from this phone. The TV is not changed. */
    fun deleteCopy() {
        app.copies.remove(tvId)
        _copy.value = null
        setSection("copy", SectionResult(messages = listOf("Copy removed from this phone.")))
    }

    // Settings

    fun loadSettings() {
        if (_settings.value == SettingsLoad.Loading) return
        _settings.value = SettingsLoad.Loading
        scope.launch {
            _settings.value = try {
                val reply = withPin(tvId, app.pins, { app.askPin(tvNow().name, it) }) { pin ->
                    session.request(CompanionRequests.getSettings(pin))
                }
                val json = reply.optJSONObject("settings") ?: throw CompanionException(
                    CompanionException.Kind.PROTOCOL, "The TV sent no settings."
                )
                SettingsLoad.Loaded(TvSettings.fromJson(json))
            } catch (e: CancellationException) {
                throw e
            } catch (e: PinCancelledException) {
                SettingsLoad.Failed("Settings need the TV's PIN.")
            } catch (e: Exception) {
                SettingsLoad.Failed(app.errorText(e).orEmpty())
            }
        }
    }

    /** Saves one section. [change] is the `settings` object from SettingsChanges. */
    fun save(section: String, change: JSONObject) {
        setSection(section, SectionResult(busy = true))
        val sent = drafts.typedIn(section)
        scope.launch {
            try {
                val reply = withPin(tvId, app.pins, { app.askPin(tvNow().name, it) }) { pin ->
                    session.request(CompanionRequests.putSettings(pin, change))
                }
                val saved = SavedReply.fromJson(reply)
                saved.settings?.let { _settings.value = SettingsLoad.Loaded(it) }
                drafts.saved(sent)
                val messages = saved.messages.ifEmpty { listOf("Saved.") }
                setSection(section, SectionResult(messages = messages))
            } catch (e: CancellationException) {
                throw e
            } catch (e: PinCancelledException) {
                setSection(section, SectionResult(error = "Nothing was saved. The TV needs its PIN."))
            } catch (e: Exception) {
                setSection(section, SectionResult(error = app.errorText(e)))
            }
        }
    }

    private val _debugLog = MutableStateFlow(DebugLogLoad())
    val debugLog: StateFlow<DebugLogLoad> = _debugLog

    /** Reads the TV's debug log. */
    fun loadDebugLog() = debugRequest { pin -> session.request(CompanionRequests.getDebugLog(pin)) }

    /** Turns the TV's debug logging on or off. */
    fun setDebugLogging(enabled: Boolean) =
        debugRequest { pin -> session.request(CompanionRequests.setDebugLog(pin, enabled, clear = false)) }

    /** Empties the TV's debug log. */
    fun clearDebugLog() = debugRequest { pin -> session.request(CompanionRequests.setDebugLog(pin, null, clear = true)) }

    private fun debugRequest(block: suspend (String?) -> JSONObject) {
        _debugLog.value = _debugLog.value.copy(busy = true, error = null)
        scope.launch {
            _debugLog.value = try {
                val reply = withPin(tvId, app.pins, { app.askPin(tvNow().name, it) }) { pin -> block(pin) }
                DebugLogLoad(log = TvDebugLog.fromJson(reply))
            } catch (e: CancellationException) {
                throw e
            } catch (e: PinCancelledException) {
                DebugLogLoad(log = _debugLog.value.log, error = "The debug log needs the TV's PIN.")
            } catch (e: Exception) {
                DebugLogLoad(log = _debugLog.value.log, error = app.errorText(e))
            }
        }
    }

    // Guide, search and library. Browsing only reads; nothing here changes what the TV shows.
    private val pageSize = 50

    private val gridPageSize = 60
    private val _grid = MutableStateFlow(BrowseLoad<GridPage>())
    val grid: StateFlow<BrowseLoad<GridPage>> = _grid
    private val _searchResults = MutableStateFlow(BrowseLoad<SearchResults>())
    val searchResults: StateFlow<BrowseLoad<SearchResults>> = _searchResults
    private val _libraryPage = MutableStateFlow(BrowseLoad<LibraryPage>())
    val libraryPage: StateFlow<BrowseLoad<LibraryPage>> = _libraryPage
    private val _libraryMovies = MutableStateFlow(true)
    val libraryMovies: StateFlow<Boolean> = _libraryMovies

    private val _gridGroup = MutableStateFlow<String?>(null)

    /** The guide category last asked for, which the TV may still be sending. */
    val gridGroup: StateFlow<String?> = _gridGroup

    // One request at a time per tab. A new one cancels the one before it, so a late answer to an
    // older question never replaces a newer one.
    private var gridJob: Job? = null
    private var searchJob: Job? = null
    private var libraryJob: Job? = null

    /** Shows a guide category from [startMs] on: the first page of its channels, with the programmes for four hours. */
    fun loadGrid(group: String, startMs: Long) {
        _gridGroup.value = group
        gridJob?.cancel()
        gridJob = browse(_grid) { gridPage(group, startMs, 0) }
    }

    /** Adds the next page of channels to the guide, for all the hours it shows, when the TV has more. */
    fun loadMoreGrid() {
        val current = _grid.value.data ?: return
        if (_grid.value.busy || current.channels.size >= current.total) return
        gridJob = browse(_grid) {
            var next = gridPage(current.group, current.startMs, current.channels.size)
            while (next.endMs < current.endMs) {
                val later = gridPage(current.group, next.endMs, current.channels.size)
                if (later.endMs <= next.endMs) break
                next = next.withLater(later)
            }
            current.withMoreChannels(next)
        }
    }

    /** Adds the next four hours to every channel the guide shows, up to [GUIDE_MAX_MS] in all. */
    fun loadLaterGrid() {
        val current = _grid.value.data ?: return
        if (_grid.value.busy || !canShowLater(current)) return
        gridJob = browse(_grid) {
            var later = gridPage(current.group, current.endMs, 0)
            while (later.channels.size < current.channels.size) {
                val more = later.withMoreChannels(gridPage(current.group, current.endMs, later.channels.size))
                if (more.channels.size == later.channels.size) break
                later = more
            }
            current.withLater(later)
        }
    }

    private suspend fun gridPage(group: String, startMs: Long, offset: Int): GridPage =
        GridPage.fromJson(session.request(CompanionRequests.getGrid(group, startMs, offset, gridPageSize)))

    private var searched: String? = null

    /** Looks for [query] on the TV. The same words again keep the results already there. */
    fun search(query: String) {
        val words = query.trim()
        val last = _searchResults.value
        if (words == searched && last.error == null && (last.busy || last.data != null)) return
        searched = words
        searchJob?.cancel()
        searchJob = browse(_searchResults) {
            val r = session.request(CompanionRequests.search(words))
            SearchResults(
                channels = r.optJSONArray("channels").objects { GuideChannel.fromJson(it) }.distinctBy { it.id },
                titles = r.optJSONArray("titles").objects { TitleItem.fromJson(it) }.distinctBy { it.key }
            )
        }
    }

    /** Forgets the search, for example when the box is emptied. */
    fun clearSearch() {
        searched = null
        searchJob?.cancel()
        _searchResults.value = BrowseLoad()
    }

    /** Shows the first page of movies or of shows. */
    fun loadLibrary(movies: Boolean) {
        _libraryMovies.value = movies
        _libraryPage.value = BrowseLoad()
        libraryJob?.cancel()
        libraryJob = browse(_libraryPage) { titles(movies, 0) }
    }

    /** Adds the next page to the library list, when the TV has more. */
    fun loadMoreLibrary() {
        val current = _libraryPage.value.data ?: return
        if (_libraryPage.value.busy || current.items.size >= current.total) return
        libraryJob = browse(_libraryPage) { current.withMore(titles(_libraryMovies.value, current.items.size)) }
    }

    private suspend fun titles(movies: Boolean, offset: Int): LibraryPage {
        val r = session.request(CompanionRequests.getLibrary(movies, offset, pageSize))
        return LibraryPage(r.optJSONArray("items").objects { TitleItem.fromJson(it) }.distinctBy { it.key }, r.optInt("total"))
    }

    /** Tunes the TV to a channel, the same as choosing it in the guide. */
    fun watchChannel(channelId: String, name: String = "") = sendToTv(tuningText(name)) {
        session.request(CompanionRequests.open(CompanionRequests.channelLink(channelId)))
    }

    /** Opens a movie or show on the TV. The TV asks for its PIN there when the title is locked. */
    fun openTitleOnTv(item: TitleItem) = sendToTv("Opening ${item.name} on the TV.") {
        session.request(CompanionRequests.openTitle(item))
    }

    private fun <T> browse(flow: MutableStateFlow<BrowseLoad<T>>, request: suspend () -> T): Job {
        flow.value = flow.value.copy(busy = true, error = null)
        return scope.launch {
            flow.value = try {
                BrowseLoad(data = request())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BrowseLoad(data = flow.value.data, error = app.errorText(e))
            }
        }
    }

    private fun sendToTv(done: String, request: suspend () -> JSONObject) {
        if (status.value !is SessionStatus.Online) {
            _message.value = "The TV is not connected."
            return
        }
        scope.launch {
            try {
                request()
                _message.value = done
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _message.value = app.errorText(e)
            }
        }
    }

    private fun setSection(section: String, result: SectionResult) {
        _sections.value = _sections.value + (section to result)
    }
}
