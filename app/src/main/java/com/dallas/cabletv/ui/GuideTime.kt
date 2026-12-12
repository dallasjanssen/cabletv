package com.dallas.cabletv.ui

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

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
