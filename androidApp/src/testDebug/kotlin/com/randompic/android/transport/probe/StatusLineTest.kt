package com.randompic.android.transport.probe

import com.randompic.transport.probe.NetworkProbe
import org.junit.Assert.assertEquals
import org.junit.Test

/** The status line of the network test screen follows the connection (issue #156). */
class StatusLineTest {

    private val peer = NetworkProbe.Peer("tcp-1", "iPhone", "4821", connectedAfterMs = 412)

    @Test
    fun aHostWithoutGuestIsWaiting() =
        assertEquals("Hosting: waiting for a guest", statusLine(NetworkProbe.State(role = NetworkProbe.Role.HOST)))

    @Test
    fun aGuestWithoutPeerIsLooking() =
        assertEquals("Joining: looking for hosts", statusLine(NetworkProbe.State(role = NetworkProbe.Role.GUEST)))

    @Test
    fun bothSidesSayWhenTheyAreConnected() {
        assertEquals("Hosting: connected", statusLine(NetworkProbe.State(role = NetworkProbe.Role.HOST, peer = peer)))
        assertEquals("Joining: connected", statusLine(NetworkProbe.State(role = NetworkProbe.Role.GUEST, peer = peer)))
    }
}
