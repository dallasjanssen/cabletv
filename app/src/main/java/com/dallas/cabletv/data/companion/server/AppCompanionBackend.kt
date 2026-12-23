package com.dallas.cabletv.data.companion.server

import android.app.Activity
import android.content.Context
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import com.dallas.cabletv.BuildConfig
import com.dallas.cabletv.data.ChannelSource
import com.dallas.cabletv.data.DebugLog
import com.dallas.cabletv.data.LineupBuildStatus
import com.dallas.cabletv.data.MODEL_BATCH_SIZE
import com.dallas.cabletv.data.channelsNeedingModel
import com.dallas.cabletv.data.channelsVisibleToAnyProfile
import com.dallas.cabletv.data.friendlyError
import com.dallas.cabletv.data.lineupSummaryJson
import com.dallas.cabletv.data.openRouterAsk
import com.dallas.cabletv.data.parseLineupCsv
import com.dallas.cabletv.data.runModelPass
import com.dallas.cabletv.data.withLineupCsv
import com.dallas.cabletv.data.EpgCache
import com.dallas.cabletv.data.LineupDoc
import com.dallas.cabletv.data.LineupStore
import com.dallas.cabletv.data.LiveChannel
import com.dallas.cabletv.data.VodItem
import com.dallas.cabletv.data.isFlaggedVod
import com.dallas.cabletv.data.isLocked
import com.dallas.cabletv.ui.categoryItems
import com.dallas.cabletv.ui.channelsIn
import com.dallas.cabletv.ui.groupsOf
import com.dallas.cabletv.data.HomeAssistantReporter
import com.dallas.cabletv.data.Profile
import com.dallas.cabletv.data.ProfileStore
import com.dallas.cabletv.data.Settings
import com.dallas.cabletv.data.SettingsStore
import com.dallas.cabletv.data.UserStateStore
import com.dallas.cabletv.data.companion.CompanionProtocol
import com.dallas.cabletv.data.tvDeviceName
import kotlinx.coroutines.runBlocking
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject

/**
 * The real [CompanionBackend]: it answers a phone by reading and changing the same stores and
 * screen state the TV's own Settings use. Compose state and the activity are reached on the main
 * thread through [main]. Saved stores are read directly, because preferences are safe to read from
 * any thread. After a change that the screen shows, [CompanionHooks.refresh] reads it back in.
 */
class AppCompanionBackend(
    private val context: Context,
    private val hooks: CompanionHooks,
    private val prefs: CompanionPrefs,
    private val settingsStore: SettingsStore,
    private val profileStore: ProfileStore,
    private val updater: SettingsUpdater,
    private val main: MainThread,
    private val activity: () -> Activity?
) : CompanionBackend {

    override val tvName: String get() = tvDeviceName(context)
    override val tvId: String get() = prefs.tvId
    override val appBuild: Int get() = BuildConfig.VERSION_CODE

    override fun isPaired(fingerprint: String): Boolean = prefs.isPaired(fingerprint)

    override fun addPaired(phone: PairedPhone) {
        prefs.addPaired(phone)
        main.run { hooks.showToast("${phone.name} is paired") }
    }

    override fun pinSet(): Boolean = settingsStore.hasPin()

    override fun checkPin(pin: String): Boolean = settingsStore.checkPin(pin)

    override fun stateMessage(): JSONObject {
        val playing = HomeAssistantReporter.nowPlaying.value
        return CompanionJson.stateMessage(hooks.screen.value, playing.state, playing.info)
    }

    override fun pressKey(code: Int) {
        main.call {
            val target = activity() ?: throw CompanionException(CompanionProtocol.Errors.BUSY, "Cable TV is not ready. Try again in a moment.")
            val down = SystemClock.uptimeMillis()
            target.dispatchKeyEvent(KeyEvent(down, down, KeyEvent.ACTION_DOWN, code, 0))
            val handled = target.dispatchKeyEvent(KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0))
            // Compose's back handler is reached through the activity, so ask it directly if the key found no taker.
            if (code == KeyEvent.KEYCODE_BACK && !handled) (target as? ComponentActivity)?.onBackPressedDispatcher?.onBackPressed()
        }
    }

    override fun openLink(link: String) {
        main.call { hooks.openLink(link) }
    }

    override fun favorites(): JSONArray {
        val (channels, active) = main.call { hooks.channels() to hooks.favorites() }
        val everyone = profileStore.profiles().flatMap { p ->
            runCatching { UserStateStore(context, p.id).favorites() }.getOrDefault(emptySet())
        }.toSet()
        return CompanionJson.favoritesJson(CompanionJson.favoriteEntries(channels, everyone + active, active))
    }

    override fun setFavorite(channelId: String, on: Boolean): JSONArray {
        // One step on the main thread, where the TV's own favorite button works too, so neither can
        // write an older list over the other's change.
        main.call {
            CompanionJson.checkFavorite(hooks.channels(), channelId, on)
            hooks.setFavorite(channelId, on)
        }
        return favorites()
    }

    override fun settings(): JSONObject = main.call { CompanionJson.settingsJson(view()) }

    override fun putSettings(settings: JSONObject): PutResult {
        val current = main.call { hooks.settings() }
        val change = runBlocking { updater.plan(current, settings) }
        val json = main.call(APPLY_TIMEOUT_MS) {
            if (change.settings != hooks.settings()) hooks.applySettings(change.settings)
            change.hiddenFilters?.let { hooks.setHiddenFilters(it) }
            change.jellyfinSignIn?.let { hooks.saveJellyfin(it) }
            if (change.jellyfinSignOut) hooks.signOutJellyfin()
            CompanionJson.settingsJson(view())
        }
        return PutResult(change.messages, json)
    }

    override fun grid(group: String, startMs: Long, offset: Int, limit: Int): GridView {
        val channels = main.call { hooks.channels() }
        val userState = UserStateStore(context, profileStore.active())
        val rows = channelsIn(group, channels, userState.favorites(), userState.recents())
        val page = rows.drop(offset.coerceAtLeast(0)).take(limit.coerceIn(1, BrowseJson.GRID_PAGE_MAX))
        val endMs = startMs + BrowseJson.GRID_WINDOW_MS
        // The programmes come from the same guide data the TV's grid draws, read on the main thread.
        val schedules = main.call { page.map { hooks.programsOf(it) } }
        val locks = locks()
        val now = System.currentTimeMillis()
        val out = JSONArray()
        page.forEachIndexed { i, ch ->
            out.put(BrowseJson.gridRow(ch, locks.channel(ch), schedules[i], startMs, endMs, now))
        }
        return GridView(JSONArray(categoryItems(groupsOf(channels))), group, startMs, endMs, rows.size, out)
    }

    override fun search(query: String): SearchView {
        val now = System.currentTimeMillis()
        val channels = BrowseJson.matchingChannels(main.call { hooks.channels() }, query)
        val (movies, shows) = main.call { hooks.vodCatalog() }
        val titles = BrowseJson.matchingTitles(movies + shows, query)
        val locks = locks()
        return SearchView(
            JSONArray(channels.map { BrowseJson.channel(it, locks.channel(it), EpgCache.nowNext(it.epgId, it.name), now) }),
            JSONArray(titles.map { BrowseJson.title(it, locks.title(it)) })
        )
    }

    override fun library(movies: Boolean, offset: Int, limit: Int): LibraryView {
        val (films, shows) = main.call { hooks.vodCatalog() }
        val all = if (movies) films else shows
        val locks = locks()
        val page = BrowseJson.libraryPage(all, offset, limit)
        return LibraryView(JSONArray(page.map { BrowseJson.title(it, locks.title(it)) }), all.size)
    }

    override fun openTitle(source: String, mediaType: String, id: String): Boolean {
        val (films, shows) = main.call { hooks.vodCatalog() }
        val item = (films + shows).firstOrNull { it.source == source && it.type == mediaType && it.id == id } ?: return false
        main.call { hooks.openTitle(item) }
        return true
    }

    /** The PIN lock terms and whether a PIN is set, read once for a whole list. */
    private inner class Locks(private val terms: List<String>, private val pinSet: Boolean) {
        fun channel(ch: LiveChannel): Boolean = isLocked(ch.name, ch.group, terms, pinSet)

        fun title(item: VodItem): Boolean = isFlaggedVod(item, terms, pinSet)
    }

    private fun locks(): Locks = Locks(main.call { hooks.settings().lockedTerms }, settingsStore.hasPin())

    override fun debugLog(): DebugLogState = DebugLogState(DebugLog.enabled(), DebugLog.read())

    override fun changeDebugLog(enabled: Boolean?, clear: Boolean): DebugLogState {
        if (clear) DebugLog.clear()
        enabled?.let { DebugLog.setEnabled(it) }
        return debugLog()
    }

    override fun exportSync(sections: List<String>): JSONObject = SyncData(SyncAdapter(), tvName).export(sections)

    override fun importSync(data: JSONObject): List<String> {
        val messages = SyncData(SyncAdapter(), tvName).import(data)
        main.call(APPLY_TIMEOUT_MS) { hooks.refresh() }
        return messages
    }

    /** What `get_settings` reports. Reads Compose state, so it runs on the main thread. */
    private fun view(): SettingsView = SettingsView(
        settings = hooks.settings(),
        channelCount = hooks.channels().size,
        hiddenFilters = hooks.hiddenFilters(),
        jellyfinSignedIn = hooks.jellyfinSignedIn(),
        profiles = profileStore.profiles(),
        activeProfileId = profileStore.active(),
        pinSet = settingsStore.hasPin()
    )

    private val lineupStore by lazy { LineupStore(context) }

    override fun lineup(): JSONObject = lineupSummaryJson(lineupStore.load(), LineupBuildStatus.get())

    override fun putLineup(csv: String?, builtin: Boolean): List<String> {
        val text = if (builtin) {
            context.assets.open(BUILT_IN_LINEUP).bufferedReader(Charsets.UTF_8).use { it.readText() }
        } else {
            csv.orEmpty()
        }
        val parsed = parseLineupCsv(text)
        if (parsed.channels.isEmpty()) {
            throw CompanionException(CompanionProtocol.Errors.INVALID, "No channels were found. Each row needs a number and a name.")
        }
        lineupStore.save(withLineupCsv(lineupStore.load(), text, System.currentTimeMillis()))
        val messages = mutableListOf("Lineup saved with ${parsed.channels.size} channels.")
        if (parsed.skipped > 0) messages += "${parsed.skipped} rows were skipped because they had no number or name."
        return messages
    }

    override fun putLineupKey(key: String?, model: String?): List<String> {
        val doc = lineupStore.load()
        val updated = doc.copy(
            openRouterKey = key ?: doc.openRouterKey,
            openRouterModel = model ?: doc.openRouterModel
        )
        lineupStore.save(updated)
        val messages = mutableListOf<String>()
        if (key != null) messages += if (key.isBlank()) "OpenRouter key removed." else "OpenRouter key saved."
        if (model != null) messages += "OpenRouter model saved."
        return messages
    }

    override fun buildLineup(): List<String> {
        val doc = lineupStore.load()
        if (doc.isEmpty) throw CompanionException(CompanionProtocol.Errors.INVALID, "Load the lineup first.")
        if (doc.openRouterKey.isBlank() || doc.openRouterModel.isBlank()) {
            throw CompanionException(CompanionProtocol.Errors.INVALID, "Add the OpenRouter key and model first.")
        }
        val settings = settingsStore.load()
        if (!LineupBuildStatus.start()) {
            throw CompanionException(CompanionProtocol.Errors.BUSY, "A lineup build is already running.")
        }
        thread(name = "lineup-build") {
            try {
                val loaded = ChannelSource.loadReport(settings).channels
                if (loaded.isEmpty()) error("No channels loaded. Check the live TV login.")
                // Only send channels that some profile still shows in the guide. Each profile's own
                // hidden list applies, falling back to the shared one, as the app does when it shows them.
                val hiddenLists = profileStore.profiles()
                    .map { p -> UserStateStore(context, p.id).hiddenFilters() ?: settings.hiddenFilters }
                    .ifEmpty { listOf(settings.hiddenFilters) }
                val channels = channelsVisibleToAnyProfile(loaded, hiddenLists)
                val batches = (channelsNeedingModel(channels, doc).size + MODEL_BATCH_SIZE - 1) / MODEL_BATCH_SIZE
                LineupBuildStatus.setTotal(batches)
                val updated = runModelPass(channels, doc, System.currentTimeMillis()) { prompt ->
                    val answer = openRouterAsk(doc.openRouterKey, doc.openRouterModel, prompt)
                    LineupBuildStatus.advance()
                    answer
                }
                lineupStore.save(updated)
                val placed = updated.assignments.values.count { it.number != null }
                LineupBuildStatus.finish("Built. $placed channels placed by the model, the rest sit in their genre blocks.")
            } catch (e: Exception) {
                DebugLog.log("lineup", "Lineup build failed", e)
                LineupBuildStatus.fail(friendlyError(e))
            }
        }
        return listOf("Building the lineup. This can take a few minutes.")
    }

    /** Lets [SyncData] read and write this TV's stores. */
    private inner class SyncAdapter : SyncTarget {
        override fun settings(): Settings = main.call { hooks.settings() }
        override fun saveSettings(settings: Settings) = main.call(APPLY_TIMEOUT_MS) { hooks.applySettings(settings) }
        override fun profiles(): List<Profile> = profileStore.profiles()
        override fun addProfile(name: String): Profile? = profileStore.add(name)
        override fun hiddenFilters(profileId: String): String? = UserStateStore(context, profileId).hiddenFilters()

        override fun setHiddenFilters(profileId: String, value: String?) {
            val store = UserStateStore(context, profileId)
            if (value == null) store.clearHiddenFilters() else store.setHiddenFilters(value)
        }

        override fun favorites(profileId: String): Set<String> = UserStateStore(context, profileId).favorites()
        override fun setFavorites(profileId: String, ids: Set<String>) = UserStateStore(context, profileId).replaceFavorites(ids)
        override fun pinRecord(): String = settingsStore.pinRecord()
        override fun setPinRecord(record: String) = settingsStore.setPinRecord(record)
        override fun lineup(): LineupDoc = LineupStore(context).load()
        override fun setLineup(doc: LineupDoc) = LineupStore(context).save(doc)
    }

    private companion object {
        const val BUILT_IN_LINEUP = "lineup/directv-streaming-2026-11-01.csv"

        /** Saving can reload the screen, so it is allowed a little longer than a plain read. */
        const val APPLY_TIMEOUT_MS = 10_000L
    }
}
