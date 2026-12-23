package com.dallas.cabletv.ui.companion

import androidx.compose.runtime.staticCompositionLocalOf
import com.dallas.cabletv.data.companion.client.RemoteKey

/** How long a key is held before it starts to repeat. */
private const val REPEAT_AFTER_MS = 400L

/** The time between two repeats of a held key. */
private const val REPEAT_EVERY_MS = 120L

/**
 * When press number [index] of a held key is due, counted from the moment it went down. The first
 * press, 0, is due at once, the next after a short wait, and the rest at an even pace.
 */
fun pressDueMs(index: Int): Long = if (index <= 0) 0L else REPEAT_AFTER_MS + (index - 1) * REPEAT_EVERY_MS

/**
 * Turns the phone's own volume buttons into the TV's volume keys while [onKey] is set. The Remote tab
 * sets it while it is open, the TV's own remote is connected and the app is in front. At any other time
 * the buttons change the phone's volume as usual.
 */
class VolumeKeys {
    var onKey: ((RemoteKey) -> Unit)? = null
    private var held: Int? = null
    private var presses = 0

    /**
     * Handles a button event and returns true when it was used here. [heldMs] is how long the button
     * has been down. A press that started here stays here until the button is let go, so the phone's
     * volume does not jump when the TV's remote drops out in the middle of it.
     */
    fun handle(keyCode: Int, down: Boolean, repeatCount: Int, heldMs: Long): Boolean {
        val key = when (keyCode) {
            RemoteKey.VOLUME_UP.atvCode -> RemoteKey.VOLUME_UP
            RemoteKey.VOLUME_DOWN.atvCode -> RemoteKey.VOLUME_DOWN
            else -> return false
        }
        if (!down) {
            if (held != keyCode) return false
            held = null
            return true
        }
        if (repeatCount == 0) {
            val send = onKey
            if (send == null) {
                held = null
                return false
            }
            held = keyCode
            presses = 1
            send(key)
            return true
        }
        if (held != keyCode) return false
        // Android repeats a held button faster than a TV wants it, so only the ones that are due are sent.
        if (heldMs >= pressDueMs(presses)) {
            presses++
            onKey?.invoke(key)
        }
        return true
    }
}

/** The phone's volume buttons, for the Remote tab. Null where nothing listens to them. */
val LocalVolumeKeys = staticCompositionLocalOf<VolumeKeys?> { null }
