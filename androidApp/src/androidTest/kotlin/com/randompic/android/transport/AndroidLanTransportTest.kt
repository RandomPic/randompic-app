package com.randompic.android.transport

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.randompic.protocol.NetMessage
import com.randompic.transport.SessionTransport
import com.randompic.transport.TransportEvent
import com.randompic.transport.nearby.MediaPayloadAssembler
import com.randompic.transport.nearby.NearbySessionTransport
import com.randompic.transport.tcp.JdkSessionCrypto
import com.randompic.transport.tcp.TcpNearbyClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.random.Random

/**
 * The local TCP transport (issue #44) on a real Android system: two transports of this process,
 * over [AndroidLanPlatform], Android's crypto providers (P-384, AES-GCM) and NSD. The game with an
 * iOS phone is tested from the Mac (scripts/test-ios.sh) against a JVM peer that runs the same code.
 */
@RunWith(AndroidJUnit4::class)
class AndroidLanTransportTest {

    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val directory = File(app.cacheDir, "lan-test").apply { deleteRecursively(); mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val phones = mutableListOf<Phone>()

    private inner class Phone(name: String) {
        val platform = AndroidLanPlatform(app, File(directory, "$name-staging"))
        val received = File(directory, "$name-received")
        val transport: SessionTransport = NearbySessionTransport(
            newClient = { listener -> TcpNearbyClient(platform, JdkSessionCrypto(), listener, scope) },
            assembler = MediaPayloadAssembler(
                DirectoryMediaFiles(received, ::isDecodableImage, uriOf = { Uri.fromFile(it).toString() })
            ),
            scope = scope
        )
        private val events = Channel<TransportEvent>(Channel.UNLIMITED).also { channel ->
            scope.launch { transport.events.collect { channel.send(it) } }
        }

        init {
            phones += this
        }

        suspend inline fun <reified T : TransportEvent> next(): T {
            while (true) {
                val event = events.receive()
                if (event is TransportEvent.Failure) error("unexpected failure: $event")
                if (event is T) return event
            }
        }
    }

    @After
    fun cleanUp() {
        phones.forEach {
            it.transport.disconnect()
            it.platform.close()
        }
        scope.cancel()
        directory.deleteRecursively()
    }

    @Test
    fun twoPhonesPlayOverSocketsWithAndroidCrypto() = runBlocking {
        withTimeout(60_000) {
            val host = Phone("host")
            val guest = Phone("guest")
            host.transport.startAdvertising("Host")
            while (host.platform.boundPort == null) delay(10)

            guest.transport.requestConnection("tcp:127.0.0.1:${host.platform.boundPort}", "Guest")
            val (atHost, atGuest) = shakeHands(host, guest)

            val hello = NetMessage.Hello("p2", "Guest", isHost = false)
            guest.transport.send(atGuest, hello)
            assertEquals(hello, host.next<TransportEvent.MessageReceived>().message)

            // A real image (the app checks that received photos decode), over several chunks.
            val photo = pngFile("photo.png")
            guest.transport.sendMedia(listOf(atGuest), "m1", Uri.fromFile(photo).toString())
            val received = host.next<TransportEvent.MediaReceived>()
            assertEquals("m1", received.mediaId)
            assertArrayEquals(photo.readBytes(), File(Uri.parse(received.localUri).path!!).readBytes())

            host.transport.sendMedia(listOf(atHost), "m2", Uri.fromFile(photo).toString())
            assertEquals("m2", guest.next<TransportEvent.MediaReceived>().mediaId)

            guest.transport.disconnect()
            assertEquals(atHost, host.next<TransportEvent.Disconnected>().endpointId)
        }
    }

    @Test
    fun aGuestFindsTheHostWithNsdAndJoinsIt() = runBlocking {
        withTimeout(60_000) {
            val host = Phone("host")
            val guest = Phone("guest")
            host.transport.startAdvertising("Host NSD")
            guest.transport.startDiscovery()

            val found = guest.next<TransportEvent.EndpointFound>().endpoint
            assertEquals("Host NSD", found.endpointName)
            assertEquals("nsd:Host NSD", found.endpointId)

            guest.transport.requestConnection(found.endpointId, "Guest")
            val (_, atGuest) = shakeHands(host, guest)
            val hello = NetMessage.Hello("p2", "Guest", isHost = false)
            guest.transport.send(atGuest, hello)
            assertEquals(hello, host.next<TransportEvent.MessageReceived>().message)
        }
    }

    /** Both sides see the same code, accept, and connect. Returns each side's id of the other. */
    private suspend fun shakeHands(host: Phone, guest: Phone): Pair<String, String> {
        val atHost = host.next<TransportEvent.ConnectionRequested>().pending
        val atGuest = guest.next<TransportEvent.ConnectionRequested>().pending
        assertEquals(atHost.authenticationDigits, atGuest.authenticationDigits)
        assertEquals("Guest", atHost.endpointName)
        host.transport.acceptConnection(atHost.endpointId)
        guest.transport.acceptConnection(atGuest.endpointId)
        host.next<TransportEvent.Connected>()
        guest.next<TransportEvent.Connected>()
        return atHost.endpointId to atGuest.endpointId
    }

    /** A 300×300 PNG of noise, which PNG cannot compress: several 64 KiB chunks. */
    private fun pngFile(name: String): File {
        val noise = Random(44)
        val bitmap = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888)
        for (x in 0 until 300) for (y in 0 until 300) {
            bitmap.setPixel(x, y, Color.rgb(noise.nextInt(256), noise.nextInt(256), noise.nextInt(256)))
        }
        val file = File(directory, name)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return file
    }
}
