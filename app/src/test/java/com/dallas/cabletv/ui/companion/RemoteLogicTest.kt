package com.dallas.cabletv.ui.companion

import com.dallas.cabletv.data.companion.client.RemoteKey
import com.dallas.cabletv.data.companion.client.SessionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteLogicTest {
    @Test
    fun aHeldKeyWaitsThenRepeatsEvenly() {
        assertEquals(listOf(0L, 400L, 520L, 640L), (0..3).map { pressDueMs(it) })
    }

    private val up = RemoteKey.VOLUME_UP.atvCode
    private val sent = mutableListOf<RemoteKey>()

    @Test
    fun volumeButtonsAreThePhonesOwnUntilARemoteTakesThem() {
        val keys = VolumeKeys()
        assertFalse(keys.handle(up, down = true, repeatCount = 0, heldMs = 0))
        assertFalse(keys.handle(up, down = false, repeatCount = 0, heldMs = 80))
        keys.onKey = { sent.add(it) }
        assertTrue(keys.handle(up, down = true, repeatCount = 0, heldMs = 0))
        assertTrue(keys.handle(up, down = false, repeatCount = 0, heldMs = 80))
        assertFalse(keys.handle(RemoteKey.BACK.atvCode, down = true, repeatCount = 0, heldMs = 0))
        assertEquals(listOf(RemoteKey.VOLUME_UP), sent)
    }

    @Test
    fun aHeldVolumeButtonRepeatsAtTheRemotesPace() {
        val keys = VolumeKeys().apply { onKey = { sent.add(it) } }
        keys.handle(up, down = true, repeatCount = 0, heldMs = 0)
        // Android repeats about every 50 ms.
        for (i in 1..16) assertTrue(keys.handle(up, down = true, repeatCount = i, heldMs = i * 50L))
        // Presses at 0, 400, 520 (550), 640 (650) and 760 (800).
        assertEquals(5, sent.size)
    }

    @Test
    fun aHoldThatLosesTheRemoteStopsWithoutMovingThePhonesVolume() {
        val keys = VolumeKeys().apply { onKey = { sent.add(it) } }
        keys.handle(up, down = true, repeatCount = 0, heldMs = 0)
        keys.onKey = null
        assertTrue(keys.handle(up, down = true, repeatCount = 9, heldMs = 500))
        assertTrue(keys.handle(up, down = false, repeatCount = 0, heldMs = 520))
        assertEquals(1, sent.size)
        assertFalse(keys.handle(up, down = true, repeatCount = 0, heldMs = 0))
    }

    @Test
    fun aHoldThatBeganOnThePhonesVolumeStaysThere() {
        val keys = VolumeKeys()
        keys.handle(up, down = true, repeatCount = 0, heldMs = 0)
        keys.onKey = { sent.add(it) }
        assertFalse(keys.handle(up, down = true, repeatCount = 9, heldMs = 500))
        assertTrue(sent.isEmpty())
    }

    @Test
    fun retriesWhileTheTvIsOffDoNotReadAsConnecting() {
        val offline = SessionStatus.Offline("")
        assertEquals(Reach.CONNECTING, nextReach(Reach.CONNECTING, SessionStatus.Connecting))
        assertEquals(Reach.OFFLINE, nextReach(Reach.CONNECTING, offline))
        assertEquals(Reach.OFFLINE, nextReach(Reach.OFFLINE, SessionStatus.Connecting))
        assertEquals(Reach.CONNECTING, nextReach(Reach.ONLINE, SessionStatus.Connecting))
    }

    @Test
    fun theHintNamesTheFix() {
        assertNull(remoteHint(Reach.ONLINE, tvRemotePaired = false, tvRemoteOn = false, poweredOn = null))
        assertNull(remoteHint(Reach.ONLINE, tvRemotePaired = true, tvRemoteOn = true, poweredOn = true))
        assertEquals(RemoteFix.OPEN_CABLE, remoteHint(Reach.OFFLINE, tvRemotePaired = true, tvRemoteOn = true, poweredOn = true)?.fix)
        assertEquals(RemoteFix.SET_UP, remoteHint(Reach.OFFLINE, tvRemotePaired = false, tvRemoteOn = false, poweredOn = null)?.fix)
        assertNull(remoteHint(Reach.OFFLINE, tvRemotePaired = true, tvRemoteOn = false, poweredOn = null)?.fix)
        assertTrue(remoteHint(Reach.OFFLINE, tvRemotePaired = true, tvRemoteOn = true, poweredOn = false)!!.text.contains("off"))
    }

    @Test
    fun onlyAFreshStartOpensTheLastTvAndOnlyWhilePaired() {
        assertEquals("a", tvToOpen(true, "a", listOf("a", "b")))
        assertNull(tvToOpen(false, "a", listOf("a", "b")))
        assertNull(tvToOpen(true, "c", listOf("a", "b")))
        assertNull(tvToOpen(true, null, listOf("a", "b")))
    }
}
