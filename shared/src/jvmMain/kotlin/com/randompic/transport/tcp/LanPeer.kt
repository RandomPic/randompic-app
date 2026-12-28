package com.randompic.transport.tcp

import com.randompic.protocol.NetMessage
import com.randompic.transport.TransportEvent
import com.randompic.transport.nearby.MediaPayloadAssembler
import com.randompic.transport.nearby.NearbySessionTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.image.BufferedImage
import java.io.File
import java.net.InetAddress
import javax.imageio.ImageIO
import kotlin.system.exitProcess

/**
 * The JVM host of the cross-platform test (issue #44), run by `scripts/test-ios.sh` while the iOS
 * app's XCTest joins it over TCP from the simulator:
 *
 * 1. writes the verification code it shows to `<dir>/jvm-code.txt`, then accepts;
 * 2. answers the guest's Hello with its own;
 * 3. checks that the photo `from-ios` has the bytes of `<dir>/from-ios.png`;
 * 4. sends back `<dir>/from-jvm.png` as `from-jvm`, and waits for the guest to leave.
 *
 * It writes `from-jvm.png` itself; the XCTest writes `from-ios.png` before sending it.
 * Usage: `LanPeerKt <port> <dir>`. Exits 0 when every step passed, 1 otherwise.
 */
fun main(args: Array<String>) {
    val port = args[0].toInt()
    val directory = File(args[1]).apply { mkdirs() }
    writePhoto(File(directory, "from-jvm.png"))
    val passed = runBlocking { withTimeoutOrNull(TIMEOUT_MS) { hostOneGuest(port, directory) } }
    say(if (passed == true) "every step passed" else "FAILED (${passed ?: "timed out"})")
    exitProcess(if (passed == true) 0 else 1)
}

private const val TIMEOUT_MS = 600_000L

/**
 * The handshake's deadline, as long as each step of the XCTest: on the loaded macOS runners, the
 * cross handshake takes from 14 to 64 s, well over the apps' [TCP_HANDSHAKE_TIMEOUT_MS].
 */
private const val HANDSHAKE_TIMEOUT_MS = 120_000L

/** One line of the peer's log, with its UTC time, to line it up with the XCTest's log. */
private fun say(text: String) = println("LAN peer ${java.time.Instant.now()}: $text")

private suspend fun hostOneGuest(port: Int, directory: File): Boolean {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val platform = JvmLanPlatform(InetAddress.getLoopbackAddress(), port, File(directory, "jvm-staging"))
    val transport = NearbySessionTransport(
        newClient = { listener -> TcpNearbyClient(platform, JdkSessionCrypto(), listener, scope, HANDSHAKE_TIMEOUT_MS, pingEveryMs = null) },
        assembler = MediaPayloadAssembler(JvmDirectoryMediaFiles(File(directory, "jvm-received"))),
        scope = scope,
        log = { say(it) }
    )
    var photoChecked = false
    transport.startAdvertising("JVM host")
    // The server starts in the background: say "listening" only once it accepts connections.
    while (platform.boundPort == null) delay(10)
    say("listening on port ${platform.boundPort} (${InetAddress.getLoopbackAddress().hostAddress})")
    try {
        transport.events.collect { event ->
            say("$event")
            when (event) {
                is TransportEvent.ConnectionRequested -> {
                    File(directory, "jvm-code.txt").writeText(event.pending.authenticationDigits)
                    transport.acceptConnection(event.pending.endpointId)
                }
                is TransportEvent.MessageReceived -> if (event.message is NetMessage.Hello) {
                    transport.send(event.endpointId, NetMessage.Hello("jvm", "JVM host", isHost = true))
                }
                is TransportEvent.MediaReceived -> {
                    val expected = File(directory, "from-ios.png").readBytes()
                    val received = File(java.net.URI(event.localUri)).readBytes()
                    check(event.mediaId == "from-ios" && received.contentEquals(expected)) {
                        "photo ${event.mediaId}: ${received.size} bytes, expected ${expected.size}"
                    }
                    photoChecked = true
                    transport.sendMedia(listOf(event.endpointId), "from-jvm", File(directory, "from-jvm.png").toURI().toString())
                }
                is TransportEvent.Disconnected -> throw GuestLeft()
                is TransportEvent.Failure -> error("transport failure: $event")
                else -> Unit
            }
        }
    } catch (e: GuestLeft) {
        // Expected end.
    } finally {
        transport.disconnect()
        platform.close()
    }
    return photoChecked
}

private class GuestLeft : Exception()

/** A 256 × 256 PNG that UIImage can open: the iOS side refuses a file that is not an image. */
private fun writePhoto(file: File) {
    val image = BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB)
    for (y in 0 until 256) for (x in 0 until 256) image.setRGB(x, y, (x shl 16) or (y shl 8) or ((x * y) and 0xFF))
    ImageIO.write(image, "png", file)
}
