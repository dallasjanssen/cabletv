package com.dallas.cabletv.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import com.dallas.cabletv.data.EpgCache
import com.dallas.cabletv.data.LiveChannel
import com.dallas.cabletv.data.NowNext
import com.dallas.cabletv.data.Program
import com.dallas.cabletv.data.StalkerClient
import com.dallas.cabletv.data.XtreamClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** How long the rows must stay put before anything is asked. Paging quickly asks for nothing. */
private const val SETTLE_MS = 300L
/** Time for the rows still on screen to redraw and ask again, when frames cannot be counted. */
private const val CHECK_MS = 150L
/** A channel key: its EPG id and its name. Rows are looked up by these in the guide database. */
private typealias ChannelKey = Pair<String?, String?>
/** Schedules a screen keeps after their rows scroll away, so scrolling back does not wait for the database. */
private const val SCHEDULE_KEEP = 400

/**
 * Guide data for every screen. The full schedule comes from [EpgCache]. Channels it has nothing for
 * fall back to the provider's short listing, fetched a few at a time so the provider is not flooded.
 * Reading [version] makes a screen redraw when the schedule is downloaded again.
 *
 * Rows ask for a short listing as they draw. Nothing is fetched until the rows have stayed put for
 * a moment, and then only for rows that are still on screen. Lookups still waiting for their turn are
 * dropped when their rows leave, and one channel is never asked twice at once.
 */
class GuideData(private val scope: CoroutineScope) {
    var epg: XtreamClient? = null
    var stalker: StalkerClient? = null
        set(value) {
            if (field != value) {
                field = value
                clearShort()
            }
        }

    var version by mutableIntStateOf(0)
        private set

    private val short = mutableStateMapOf<String, Pair<Long, NowNext>>()
    private val gate = Semaphore(3)

    // Everything below is only touched on the main thread: from composition, and from [scope].
    /** Read by every row that is waiting for a short listing. Changing it makes the rows still on screen ask again. */
    private var onScreenCheck by mutableIntStateOf(0)
    /** Channels asked for since the last check. */
    private val asked = HashSet<String>()
    /** Channels whose rows asked again during the check, so they are still on screen. */
    private val stillShown = LinkedHashMap<String, LiveChannel>()
    private var checking = false
    private var settle: Job? = null
    /** Lookups queued or running, by channel id. */
    private val inFlight = HashMap<String, Job>()
    /** Lookups that are already talking to the provider. They are left to finish. */
    private val running = HashSet<Job>()

    /** Drops the short now-and-next cache so those channels ask the provider again. */
    fun clearShort() {
        short.clear()
        settle?.cancel()
        settle = null
        checking = false
        asked.clear()
        stillShown.clear()
        inFlight.values.forEach { it.cancel() }
        inFlight.clear()
    }

    /** Call after the full schedule is downloaded, so screens pick it up. */
    fun scheduleUpdated() {
        version++
    }

    /**
     * Guide listings a row has asked for, read on a background thread. Drawing reads only what is already here:
     * a row that is still waiting shows the last answer it had, or nothing the first time. [warmed] changes when
     * a batch lands, so the rows that asked draw again.
     */
    var warmed by mutableIntStateOf(0)
        private set

    // Main thread only: rows ask from composition, and the batch below posts its answers back to the main thread.
    private val pendingNow = LinkedHashSet<ChannelKey>()
    private val pendingSchedule = LinkedHashSet<ChannelKey>()
    private val lastNow = HashMap<ChannelKey, NowNext?>()
    private val lastSchedule = object : LinkedHashMap<ChannelKey, List<Program>>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ChannelKey, List<Program>>?): Boolean =
            size > SCHEDULE_KEEP
    }
    private var warmJob: Job? = null

    /** What is on now and next, or null while it loads or when there is no guide for the channel. */
    fun nowNext(ch: LiveChannel): NowNext? {
        @Suppress("UNUSED_VARIABLE") val v = version
        @Suppress("UNUSED_VARIABLE") val w = warmed
        // Still loading: nothing is asked of the provider until the guide has answered.
        val fromGuide = guideNowNext(ch)?.value ?: return null
        if (fromGuide.now != null) return fromGuide
        return shortListing(ch) ?: fromGuide
    }

    /**
     * What is on now from data already downloaded. Never asks the provider, so it is safe for long lists.
     * The database is read on a background thread, so this is a suspend function and is called from a coroutine.
     */
    suspend fun peekNow(ch: LiveChannel): Program? {
        val fromGuide = withContext(Dispatchers.IO) { EpgCache.nowNext(ch.epgId, ch.providerName) }
        fromGuide?.now?.let { return it }
        val raw = short[ch.id]?.second?.now ?: return null
        // The short listing is not in the guide database, so it is shifted on the way out. The database
        // path already shifted, and this does not shift that programme again.
        return EpgCache.forDisplay(listOf(raw)).first()
    }

    /**
     * Every known programme for a channel, oldest first. Reads the database on the calling thread, so it is for
     * screens that are not drawing rows, such as the phone companion. Drawing rows use [scheduleForRow].
     */
    fun schedule(ch: LiveChannel, withDesc: Boolean = false): List<Program> {
        @Suppress("UNUSED_VARIABLE") val v = version
        return withShortListing(ch, EpgCache.schedule(ch.epgId, ch.providerName, withDesc))
    }

    /**
     * The programmes to draw for a row: what the guide has read so far, plus the provider's short listing for
     * the current hour. Never reads the database while drawing. Null the first time, until a background read lands.
     */
    fun scheduleForRow(ch: LiveChannel): List<Program>? {
        @Suppress("UNUSED_VARIABLE") val v = version
        @Suppress("UNUSED_VARIABLE") val w = warmed
        val key = ch.epgId to ch.providerName
        val full = EpgCache.peekSchedule(ch.epgId, ch.providerName)
            ?: lastSchedule[key]
            ?: run {
                requestWarm(ch)
                return null
            }
        if (EpgCache.peekSchedule(ch.epgId, ch.providerName) == null) requestWarm(ch)
        return withShortListing(ch, full)
    }

    /**
     * The last merged list built for each channel. Rows compare lists by identity, so the same list is handed back
     * while the grid and the short listing are unchanged. Otherwise every redraw would rebuild the row's cells.
     */
    private class Merged(val full: List<Program>, val short: NowNext, val out: List<Program>)
    private val merged = object : LinkedHashMap<ChannelKey, Merged>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ChannelKey, Merged>?): Boolean =
            size > SCHEDULE_KEEP
    }

    /** Adds the provider's short listing where the downloaded grid misses the current hour. */
    private fun withShortListing(ch: LiveChannel, full: List<Program>): List<Program> {
        val now = System.currentTimeMillis()
        if (full.any { now >= it.start && now < it.end }) return full
        // The downloaded grid can miss the current hour. The provider's short listing fills that hole.
        val nn = shortListing(ch) ?: return full
        val key = ch.epgId to ch.name
        merged[key]?.let { if (it.full === full && it.short == nn) return it.out }
        val extra = listOfNotNull(nn.now, nn.next).filter { p -> p.end > p.start && full.none { it.start == p.start } }
        val out = if (extra.isEmpty()) full else (full + extra).sortedBy { it.start }
        merged[key] = Merged(full, nn, out)
        return out
    }

    /**
     * Now and next from the guide. Returns null while the row is still waiting, and asks for the read. The last
     * answer is used until the new one lands, so a row does not blank when the minute changes.
     */
    private fun guideNowNext(ch: LiveChannel): EpgCache.Loaded<NowNext?>? {
        val loaded = EpgCache.peekNowNext(ch.epgId, ch.providerName)
        if (loaded != null) return loaded
        requestWarm(ch)
        val key = ch.epgId to ch.providerName
        return if (key in lastNow) EpgCache.Loaded(lastNow[key]) else null
    }

    /** Queues a background read for a row's channel when the guide has not been read for it in this minute. */
    private fun requestWarm(ch: LiveChannel) {
        val key = ch.epgId to ch.providerName
        if (EpgCache.peekNowNext(ch.epgId, ch.providerName) == null) pendingNow += key
        if (EpgCache.peekSchedule(ch.epgId, ch.providerName) == null) pendingSchedule += key
        if (pendingNow.isEmpty() && pendingSchedule.isEmpty()) return
        if (warmJob?.isActive == true) return
        warmJob = scope.launch { drainWarm() }
    }

    /** Reads everything queued, then everything queued while that ran, so a batch of rows costs one redraw. */
    private suspend fun drainWarm() {
        while (pendingNow.isNotEmpty() || pendingSchedule.isNotEmpty()) {
            val nowKeys = pendingNow.toList()
            val schedKeys = pendingSchedule.toList()
            pendingNow.clear()
            pendingSchedule.clear()
            val (nowAnswers, schedAnswers) = withContext(Dispatchers.IO) {
                nowKeys.associateWith { (epgId, name) -> EpgCache.nowNext(epgId, name) } to
                    schedKeys.associateWith { (epgId, name) -> EpgCache.schedule(epgId, name) }
            }
            lastNow.putAll(nowAnswers)
            lastSchedule.putAll(schedAnswers)
            warmed++
        }
    }

    private fun shortListing(ch: LiveChannel): NowNext? {
        val cached = short[ch.id]
        val now = System.currentTimeMillis()
        // Stale is judged on the time the viewer sees, which may differ from the provider's clock.
        val displayEnd = cached?.second?.now?.let { EpgCache.forDisplay(listOf(it)).first().end } ?: Long.MAX_VALUE
        // The short listing only covers now and next, so it is fetched again once "now" has ended.
        val stale = cached == null || now - cached.first > 15 * 60_000L || displayEnd < now
        if (stale) {
            // Reading this ties the row to the on-screen check below.
            @Suppress("UNUSED_VARIABLE") val check = onScreenCheck
            request(ch)
        }
        val raw = cached?.second ?: return null
        return EpgCache.forDisplay(raw)
    }

    private fun canAsk(ch: LiveChannel): Boolean = when (ch.origin) {
        // A playlist channel's id is not an Xtream stream id, so only the matching login is asked.
        "playlist" -> false
        "stalker" -> stalker != null
        else -> epg != null
    }

    private fun request(ch: LiveChannel) {
        if (!canAsk(ch)) return
        if (checking) {
            stillShown[ch.id] = ch
            return
        }
        if (ch.id in inFlight) return
        // A row drawing again for another reason does not hold the others back.
        if (!asked.add(ch.id) && settle?.isActive == true) return
        settle?.cancel()
        settle = scope.launch {
            delay(SETTLE_MS)
            val ready = try {
                checking = true
                stillShown.clear()
                onScreenCheck++
                // Rows still on screen redraw now and ask again. Rows that scrolled away are gone and do not.
                if (runCatching { repeat(3) { withFrameNanos { } } }.isFailure) delay(CHECK_MS)
                stillShown.values.toList()
            } finally {
                checking = false
                asked.clear()
                stillShown.clear()
            }
            val keep = ready.mapTo(HashSet()) { it.id }
            val dropped = inFlight.filter { (id, job) -> id !in keep && job !in running }
            dropped.forEach { (id, job) ->
                job.cancel()
                inFlight.remove(id)
            }
            ready.forEach { fetch(it) }
        }
    }

    private fun fetch(ch: LiveChannel) {
        if (ch.id in inFlight || !canAsk(ch)) return
        val xtream = epg
        val portal = stalker
        val id = ch.id
        inFlight[id] = scope.launch {
            val me = coroutineContext[Job]
            try {
                gate.withPermit {
                    if (me != null) running += me
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            if (ch.origin == "stalker") portal!!.shortEpg(id) else xtream!!.nowNext(id)
                        }.getOrNull()
                    }
                    // A failed lookup is remembered as empty, so it is retried later instead of on every redraw.
                    short[id] = System.currentTimeMillis() to (result ?: NowNext(null, null))
                }
            } finally {
                if (me != null) running -= me
                if (inFlight[id] === me) inFlight.remove(id)
            }
        }
    }
}
