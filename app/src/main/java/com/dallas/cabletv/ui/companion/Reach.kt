package com.dallas.cabletv.ui.companion

import com.dallas.cabletv.data.companion.client.SessionStatus

/** Whether Cable TV on the TV can be reached, as the screen says it. */
enum class Reach { CONNECTING, ONLINE, OFFLINE }

/**
 * What to show after [status], when [before] was showing. The connection is tried again and again while
 * the TV is off, and those tries do not count as connecting, so the screen does not flicker between the two.
 */
fun nextReach(before: Reach, status: SessionStatus): Reach = when (status) {
    is SessionStatus.Online -> Reach.ONLINE
    is SessionStatus.Connecting -> if (before == Reach.OFFLINE) Reach.OFFLINE else Reach.CONNECTING
    else -> Reach.OFFLINE
}

/** What the button beside a [RemoteHint] does. */
enum class RemoteFix(val label: String) { OPEN_CABLE("Open Cable TV"), SET_UP("Set up") }

/** One line about why some or all of the remote's keys do nothing, and the way to fix it, if there is one. */
data class RemoteHint(val text: String, val fix: RemoteFix? = null)

/**
 * The line above the remote's keys, or null when there is nothing to say. [tvRemotePaired] is true once
 * the TV's own remote is set up, and [tvRemoteOn] while it is connected. [poweredOn] is null when the TV
 * has not said.
 */
fun remoteHint(reach: Reach, tvRemotePaired: Boolean, tvRemoteOn: Boolean, poweredOn: Boolean?): RemoteHint? = when {
    tvRemoteOn && poweredOn == false -> RemoteHint("The TV is off. Tap Power to turn it on.")
    reach == Reach.ONLINE -> null
    tvRemoteOn && reach == Reach.OFFLINE -> RemoteHint("Cable TV is closed on the TV.", RemoteFix.OPEN_CABLE)
    tvRemoteOn -> null
    reach == Reach.CONNECTING -> RemoteHint("Connecting to the TV.")
    tvRemotePaired -> RemoteHint("Can't reach the TV. Check that it is on.")
    else -> RemoteHint("Open Cable TV on the TV, or set up its own remote to use it any time.", RemoteFix.SET_UP)
}
