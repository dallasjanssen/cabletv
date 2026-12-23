package com.dallas.cabletv.ui.companion

import com.dallas.cabletv.data.companion.client.GridPage

/** Half hours across the grid, as the TV's guide draws them. */
internal const val SLOT_MS = 30 * 60_000L

/** The most time one guide holds. Past this, Tonight and Tomorrow start a new one. */
internal const val GUIDE_MAX_MS = 24 * 60 * 60_000L

/** True while the guide may still grow to the right. */
internal fun canShowLater(page: GridPage): Boolean = page.channels.isNotEmpty() && page.endMs - page.startMs < GUIDE_MAX_MS

/** True when a list showing [lastVisible] of [count] rows is close enough to its end to get the next page. */
internal fun nearEnd(lastVisible: Int, count: Int, ahead: Int = 10): Boolean = count > 0 && lastVisible >= count - ahead

/**
 * The part of the guide worth drawing, in milliseconds from its start: what is on screen and a little on
 * each side. It moves in whole hours, so scrolling redraws the rows now and then, not on every step.
 */
internal fun drawnSpan(scrollPx: Int, viewportPx: Int, slotPx: Float): LongRange {
    val hourPx = slotPx * 2
    val first = (scrollPx / hourPx).toInt() - 1
    val last = ((scrollPx + viewportPx) / hourPx).toInt() + 2
    return first.coerceAtLeast(0) * 2 * SLOT_MS..last * 2 * SLOT_MS
}
