package com.randompic.transport.tcp

import com.randompic.protocol.NetMessage
import com.randompic.transport.SessionTransport
import com.randompic.transport.TransportEvent
import com.randompic.transport.nearby.MediaPayloadAssembler
import com.randompic.transport.nearby.NearbySessionTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.net.InetAddress
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** The shared transport over [TcpNearbyClient] and real sockets on the loopback (issue #44). */
class JvmSocketTransportTest {
    private val directory: File = Files.createTempDirectory("lan").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private inner class Phone(name: String) {
        val platform = JvmLanPlatform(InetAddress.getLoopbackAddress(), 0, File(directory, "$name-staging"))
        val transport: SessionTransport = NearbySessionTransport(
            newClient = { listener -> TcpNearbyClient(platform, JdkSessionCrypto(), listener, scope) },
            assembler = MediaPayloadAssembler(JvmDirectoryMediaFiles(File(directory, "$name-received"))),
            scope = scope
        )
        val events = Channel<TransportEvent>(Channel.UNLIMITED).also { channel ->
            scope.launch { transport.events.collect { channel.send(it) } }
        }

        suspend inline fun <reified T : TransportEvent> next(): T {
            while (true) {
                val event = events.receive()
                if (event is TransportEvent.Failure) error("unexpected failure: $event")
                if (event is T) return event
            }
        }
    }

    @AfterTest
    fun cleanUp() {
        scope.cancel()
        directory.deleteRecursively()
    }

    @Test
    fun twoPhonesShakeHandsAndExchangeMessagesAndPhotosOverSockets() = runBlocking {
        withTimeout(30_000) {
            val host = Phone("host")
            val guest = Phone("guest")
            host.transport.startAdvertising("Host")
            while (host.platform.boundPort == null) kotlinx.coroutines.delay(10)

            guest.transport.requestConnection("tcp:127.0.0.1:${host.platform.boundPort}", "Guest")
            val atHost = host.next<TransportEvent.ConnectionRequested>().pending
            val atGuest = guest.next<TransportEvent.ConnectionRequested>().pending
            assertEquals(atHost.authenticationDigits, atGuest.authenticationDigits)
            assertEquals("Guest", atHost.endpointName)
            assertEquals("Host", atGuest.endpointName)
            host.transport.acceptConnection(atHost.endpointId)
            guest.transport.acceptConnection(atGuest.endpointId)
            host.next<TransportEvent.Connected>()
            guest.next<TransportEvent.Connected>()

            val hello = NetMessage.Hello("p2", "Guest", isHost = false)
            guest.transport.send(atGuest.endpointId, hello)
            assertEquals(hello, host.next<TransportEvent.MessageReceived>().message)

            // Several chunks, both ways.
            val photo = ByteArray(300_000) { (it * 31 % 251).toByte() }
            val file = File(directory, "photo.png").apply { writeBytes(photo) }
            guest.transport.sendMedia(listOf(atGuest.endpointId), "m1", file.toURI().toString())
            val received = host.next<TransportEvent.MediaReceived>()
            assertEquals("m1", received.mediaId)
            assertContentEquals(photo, File(java.net.URI(received.localUri)).readBytes())

            host.transport.sendMedia(listOf(atHost.endpointId), "m2", file.toURI().toString())
            assertEquals("m2", guest.next<TransportEvent.MediaReceived>().mediaId)

            guest.transport.disconnect()
            assertEquals(atHost.endpointId, host.next<TransportEvent.Disconnected>().endpointId)
            host.transport.disconnect()
            host.platform.close()
            guest.platform.close()
        }
    }
}
