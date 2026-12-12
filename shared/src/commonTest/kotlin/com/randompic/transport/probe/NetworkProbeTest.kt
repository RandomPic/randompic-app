@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.randompic.transport.probe

import com.randompic.transport.fake.FakeNetwork
import com.randompic.transport.fake.FakeTransport
import com.randompic.transport.fake.LinkConditions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The network test screen's logic (issue #156) on the fake transport, in virtual time. */
class NetworkProbeTest {

    /** 50 ms of latency and 1,000 bytes per second: a 500-byte photo takes 550 ms. */
    private val slowLink = LinkConditions(latencyMs = 50, bytesPerSecond = 1_000)
    private val photoUri = "content://test/probe.png"

    private class Phone(val device: FakeTransport, val probe: NetworkProbe)

    private fun TestScope.phones(): Pair<Phone, Phone> {
        val network = FakeNetwork(this, Random(3), slowLink)
        // The probes collect forever: in the background, eagerly, as the app's main thread would.
        val collectors = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
        fun phone(): Phone {
            val device = network.newDevice()
            return Phone(device, NetworkProbe(device, collectors) { testScheduler.currentTime })
        }
        return phone() to phone()
    }

    private fun TestScope.wait(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private fun TestScope.connected(): Pair<Phone, Phone> {
        val (host, guest) = phones()
        host.probe.host("Alice")
        guest.probe.join("Bob")
        wait(100)
        guest.probe.connect(guest.probe.state.value.found.single().endpointId)
        wait(1_000)
        return host to guest
    }

    @Test
    fun aGuestFindsTheHostAndBothSidesShowTheSameCodeOnceConnected() = runTest {
        val (host, guest) = phones()
        host.probe.host("Alice")
        guest.probe.join("Bob")
        wait(100)

        val found = guest.probe.state.value.found.single()
        assertEquals("Alice", found.endpointName)

        guest.probe.connect(found.endpointId)
        wait(1_000)

        val atHost = assertNotNull(host.probe.state.value.peer)
        val atGuest = assertNotNull(guest.probe.state.value.peer)
        assertEquals("Bob", atHost.name)
        assertEquals("Alice", atGuest.name)
        assertEquals(atHost.code, atGuest.code)
        assertNotNull(atHost.connectedAfterMs)
        assertNotNull(atGuest.connectedAfterMs)
    }

    @Test
    fun theSenderTimesAPhotoUntilTheReceiverConfirmsIt() = runTest {
        val (host, guest) = connected()
        guest.device.addLocalMedia(photoUri, ByteArray(500) { it.toByte() })

        guest.probe.sendTestPhoto(photoUri, bytes = 500)
        wait(10_000)

        assertEquals(1, host.probe.state.value.receivedPhotos)
        val transfer = guest.probe.state.value.sent.single()
        // 550 ms for the photo, then 50 ms for the receiver's confirmation.
        assertEquals(600, transfer.elapsedMs)
        assertEquals(833, transfer.bytesPerSecond)
    }

    @Test
    fun theHostTimesItsOwnPhotoToo() = runTest {
        val (host, guest) = connected()
        host.device.addLocalMedia(photoUri, ByteArray(500))

        host.probe.sendTestPhoto(photoUri, bytes = 500)
        wait(10_000)

        assertEquals(1, guest.probe.state.value.receivedPhotos)
        assertEquals(600, host.probe.state.value.sent.single().elapsedMs)
    }

    @Test
    fun aPhotoWaitsForItsConfirmation() = runTest {
        val (_, guest) = connected()
        guest.device.addLocalMedia(photoUri, ByteArray(500))

        guest.probe.sendTestPhoto(photoUri, bytes = 500)
        wait(599)

        assertNull(guest.probe.state.value.sent.single().elapsedMs)
    }

    @Test
    fun nothingIsSentWithoutAPeer() = runTest {
        val (host, _) = phones()
        host.probe.host("Alice")

        host.probe.sendTestPhoto(photoUri, bytes = 500)

        assertEquals(emptyList(), host.probe.state.value.sent)
        assertEquals("no peer to send to", host.probe.state.value.log.last())
    }

    @Test
    fun stoppingLeavesThePeerAndClearsTheScreen() = runTest {
        val (host, guest) = connected()

        guest.probe.stop()
        wait(1_000)

        assertEquals(NetworkProbe.State(), guest.probe.state.value)
        assertNull(host.probe.state.value.peer)
    }
}
