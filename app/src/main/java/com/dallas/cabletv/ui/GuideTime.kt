package com.dallas.cabletv.ui

import com.dallas.cabletv.data.GuideSelection
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToLong

/** When the guide's Tonight button goes to, on the local clock. */
private const val TONIGHT_HOUR = 19

/** 7:00 PM today in [zone], or null once that has passed. */
internal fun tonightStart(now: Long, zone: TimeZone): Long? {
    val c = Calendar.getInstance(zone).apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, TONIGHT_HOUR)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    return c.timeInMillis.takeIf { it > now }
}

/** The same clock time tomorrow, which is 23 or 25 hours away when the clocks change in between. */
internal fun sameTimeTomorrow(now: Long, zone: TimeZone): Long =
    Calendar.getInstance(zone).apply {
        timeInMillis = now
        add(Calendar.DAY_OF_MONTH, 1)
    }.timeInMillis

/** Where the grid starts to show [time]: its local half hour, kept inside what the guide covers. */
internal fun windowFor(time: Long, zone: TimeZone, earliest: Long, latest: Long): Long =
    localSlotStart(time, zone.getOffset(time).toLong()).coerceIn(earliest, latest)

/**
 * The window start [delta] away, stopping at [earliest] and [latest]. Right can walk the grid past
 * [latest], and a jump forward from there stays put instead of going back.
 */
internal fun jumpWindow(windowStart: Long, delta: Long, earliest: Long, latest: Long): Long = when {
    delta > 0 -> maxOf(windowStart, minOf(windowStart + delta, latest))
    else -> minOf(windowStart, maxOf(windowStart + delta, earliest))
}

/** The highlight's time after the grid moves, in the same place across the screen as before. */
internal fun anchorAfterJump(anchor: Long, oldStart: Long, newStart: Long, span: Long): Long =
    newStart + (anchor - oldStart).coerceIn(0L, span - 1)

/** A short weekday, such as Sun, when [time] is not on the same day as [now]. Null for today. */
internal fun dayMark(time: Long, now: Long, zone: TimeZone): String? {
    val format = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = zone }
    if (format.format(Date(time)) == format.format(Date(now))) return null
    return SimpleDateFormat("EEE", Locale.US).apply { timeZone = zone }.format(Date(time))
}

// The phone's guide keeps the time at its left edge and turns it into pixels only to draw. A slot is
// half an hour, and [slotPx] is how wide one is.

/** How many pixels [ms] of time takes up. */
internal fun timeToPx(ms: Long, slotPx: Float): Float = ms.toFloat() / SLOT * slotPx

/** How much time [px] covers. */
internal fun pxToTime(px: Float, slotPx: Float): Long =
    if (slotPx <= 0f) 0L else (px.toDouble() * SLOT / slotPx).roundToLong()

/** The left edge after a swipe of [px], which is positive toward later. It stops at the guide's two ends. */
internal fun scrolledStart(start: Long, px: Float, slotPx: Float, earliest: Long, latest: Long): Long =
    (start + pxToTime(px, slotPx)).coerceIn(earliest, maxOf(earliest, latest))

/** The latest left edge: the guide's last half hour is then the last one on screen. */
internal fun latestStart(earliest: Long, lastWindow: Long, span: Long): Long = maxOf(earliest, lastWindow + SLOT - span)

/** A stretch of time whose cells are built, from [from] up to [to]. */
internal data class GuideStretch(val from: Long, val to: Long)

/**
 * The time to build cells for when the left edge is at [start] and [span] fits on screen. It runs from
 * one half hour before the screen to one after it, and starts on a local half hour, so it changes only
 * when a swipe crosses one.
 */
internal fun stretchAround(start: Long, span: Long, zone: TimeZone): GuideStretch {
    val from = localSlotStart(start, zone.getOffset(start).toLong()) - SLOT
    val slots = Math.floorDiv(span + SLOT - 1, SLOT) + 3
    return GuideStretch(from, from + slots * SLOT)
}

/**
 * Where a glide from [start] to [target] begins. A long one starts one and a half screens away, so
 * Tomorrow slides in without drawing the whole day on the way.
 */
internal fun glideStart(start: Long, target: Long, span: Long): Long {
    val reach = span + span / 2
    return start.coerceIn(target - reach, target + reach)
}

/**
 * How far a cell's title moves in from the cell's left edge, so it stays readable when the cell starts
 * [hiddenPx] off screen. It stops while [minPx] of the cell is left, and slides away with the rest.
 */
internal fun titleShift(hiddenPx: Float, cellPx: Float, minPx: Float): Float =
    hiddenPx.coerceIn(0f, maxOf(0f, cellPx - minPx))

/** What a phone's guide offers for a programme. */
internal enum class TouchChoice { WatchNow, FromStart, Remind, Record }

/** The choices for a programme, first one first. Empty for one that has ended and cannot be replayed. */
internal fun touchChoices(selection: GuideSelection): List<TouchChoice> = when (selection) {
    GuideSelection.WatchLive -> listOf(TouchChoice.WatchNow)
    GuideSelection.LiveOrStart -> listOf(TouchChoice.WatchNow, TouchChoice.FromStart)
    GuideSelection.Replay -> listOf(TouchChoice.FromStart)
    GuideSelection.Later -> listOf(TouchChoice.Remind, TouchChoice.Record)
    GuideSelection.Unavailable -> emptyList()
}

/** The day at the left edge of the phone's guide: Today, Tomorrow, Yesterday, or a short weekday and date. */
internal fun dayLabel(time: Long, now: Long, zone: TimeZone): String {
    val key = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = zone }
    fun dayAway(days: Int) = key.format(
        Calendar.getInstance(zone).apply {
            timeInMillis = now
            add(Calendar.DAY_OF_MONTH, days)
        }.time
    )
    return when (key.format(Date(time))) {
        dayAway(0) -> "Today"
        dayAway(1) -> "Tomorrow"
        dayAway(-1) -> "Yesterday"
        else -> SimpleDateFormat("EEE, MMM d", Locale.US).apply { timeZone = zone }.format(Date(time))
    }
}
