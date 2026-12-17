package com.dallas.cabletv.ui

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.dallas.cabletv.data.DebugLog

/**
 * Notices a live stream that has frozen without raising an error, and asks for recovery in steps.
 *
 * A stream counts as frozen when it sits in buffering for [BUFFERING_MS], or when it claims to be
 * playing but its position has not moved for [FROZEN_MS]. Each time that happens [onStall] is called
 * with a step number that goes up by one: 1 is a jump to the live edge, 2 is a full reload, and 3 or
 * more means give up and show no signal. The step goes back to zero as soon as the picture moves.
 */
class StallWatchdog(
    private val tag: String,
    private val player: () -> ExoPlayer,
    /** False while nothing should be playing, for example paused, a replay, or already failed. */
    private val active: () -> Boolean,
    private val onStall: (step: Int) -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private var step = 0
    private var lastPosition = -1L
    private var lastMovedAt = 0L
    private var bufferingSince = 0L
    private var running = false

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            runCatching { check() }
            handler.postDelayed(this, CHECK_MS)
        }
    }

    fun start() {
        if (running) return
        running = true
        reset()
        handler.postDelayed(tick, CHECK_MS)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(tick)
    }

    private fun reset() {
        lastPosition = -1L
        lastMovedAt = SystemClock.elapsedRealtime()
        bufferingSince = 0L
    }

    private fun check() {
        val exo = player()
        val now = SystemClock.elapsedRealtime()
        val state = exo.playbackState
        val wants = active() && exo.playWhenReady &&
            exo.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
        if (!wants || (state != Player.STATE_BUFFERING && state != Player.STATE_READY)) {
            step = 0
            reset()
            return
        }
        val position = exo.currentPosition
        if (position != lastPosition) {
            // Moving forward means the picture is alive, so the next freeze starts from step one.
            if (lastPosition >= 0L && state == Player.STATE_READY) step = 0
            lastPosition = position
            lastMovedAt = now
        }
        if (state == Player.STATE_BUFFERING) {
            if (bufferingSince == 0L) bufferingSince = now
        } else {
            bufferingSince = 0L
        }
        val stuckBuffering = bufferingSince != 0L && now - bufferingSince >= BUFFERING_MS
        val stuckFrozen = state == Player.STATE_READY && now - lastMovedAt >= FROZEN_MS
        if (!stuckBuffering && !stuckFrozen) return
        step++
        DebugLog.log(tag, "Stream frozen (${if (stuckBuffering) "buffering" else "no movement"}), recovery step $step")
        reset()
        onStall(step)
    }

    companion object {
        const val CHECK_MS = 2_000L
        const val BUFFERING_MS = 15_000L
        const val FROZEN_MS = 6_000L
    }
}
