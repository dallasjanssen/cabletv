package com.dallas.cabletv.data

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** What /meta reports besides the build: whether Cable TV is busy, when that was written, and the profile. */
data class SharedState(val busy: Boolean, val updatedAt: Long, val profile: String) {
    companion object {
        val EMPTY = SharedState(false, 0L, "")
    }
}

/**
 * The small state file behind content://.../meta, saved where [FavoritesProvider] can read it while Cable TV
 * is not running. Same pattern as [LastWatchedShare]: temp file then rename, and Lounge is told only when
 * something changed. Busy means a recording is running, or a channel or title is playing with the app on screen.
 * Updates run on one background thread, so callers may be on any thread.
 */
object StateShare {
    private const val FILE = "shared_state.json"
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "state-share").apply { isDaemon = true } }
    private val lock = Any()
    private var recording = false
    private var playing = false

    fun uri(context: Context): Uri = Uri.parse("content://${context.packageName}.favorites/meta")

    fun toJson(state: SharedState): String = JSONObject().apply {
        put("busy", if (state.busy) 1 else 0)
        put("updated_at", state.updatedAt)
        put("profile", state.profile)
    }.toString()

    fun fromJson(text: String?): SharedState {
        if (text.isNullOrBlank()) return SharedState.EMPTY
        return runCatching {
            val o = JSONObject(text)
            SharedState(o.optInt("busy") == 1, o.optLong("updated_at"), o.optString("profile"))
        }.getOrDefault(SharedState.EMPTY)
    }

    /** A recording started or ended. */
    fun setRecording(context: Context, value: Boolean) {
        synchronized(lock) { recording = value }
        refresh(context)
    }

    /** A channel or title is on screen and playing or paused, or nothing is. */
    fun setPlaying(context: Context, value: Boolean) {
        synchronized(lock) { playing = value }
        refresh(context)
    }

    /** Re-reads the active profile name, for example after the profile changed. */
    fun refresh(context: Context) {
        val app = context.applicationContext
        io.execute { runCatching { write(app) } }
    }

    private fun write(context: Context) {
        val busy = synchronized(lock) { recording || playing }
        val profiles = ProfileStore(context)
        val active = profiles.active()
        val name = profiles.profiles().firstOrNull { it.id == active }?.name.orEmpty()
        val old = load(context)
        // The time moves only when busy or the profile changes, so an unchanged state is not rewritten.
        if (old.busy == busy && old.profile == name && File(context.filesDir, FILE).exists()) return
        val text = toJson(SharedState(busy, System.currentTimeMillis(), name))
        val file = File(context.filesDir, FILE)
        val temp = File(context.filesDir, "$FILE.tmp")
        temp.writeText(text)
        if (!temp.renameTo(file)) {
            file.writeText(text)
            temp.delete()
        }
        context.contentResolver.notifyChange(uri(context), null)
    }

    fun load(context: Context): SharedState =
        fromJson(runCatching { File(context.filesDir, FILE).readText() }.getOrNull())
}
