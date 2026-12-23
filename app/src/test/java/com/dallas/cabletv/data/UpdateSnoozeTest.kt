package com.dallas.cabletv.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateSnoozeTest {
    @Test
    fun offersShowUntilLaterIsChosen() {
        assertFalse(UpdateSnooze().active(5L))
    }

    @Test
    fun laterLastsUntilTheNextCheckIsDue() {
        val snooze = UpdateSnooze()
        snooze.later(checkedAt = 1_000L)
        assertTrue(snooze.active(1_000L + UPDATE_RECHECK_MS - 1))
        assertFalse(snooze.active(1_000L + UPDATE_RECHECK_MS))
    }
}
