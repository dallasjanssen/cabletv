package com.dallas.cabletv.data

/**
 * What was settled about a title on this device (finished, or marked), together with what the server
 * had said about it until then. Lists loaded earlier still carry that old answer, so while a title
 * still looks that way, what happened here counts for more. Once the server says something else, it wins.
 */
data class SettledTitle(
    val serverPositionMs: Long,
    val serverPlayed: Boolean,
    /** Whether it is now watched, or null when only the saved place was dropped. */
    val watched: Boolean?
) {
    fun appliesTo(item: VodItem): Boolean = item.positionMs == serverPositionMs && item.played == serverPlayed
}
