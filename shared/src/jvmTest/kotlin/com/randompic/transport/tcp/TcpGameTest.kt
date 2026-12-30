package com.randompic.transport.tcp

import com.randompic.game.GameModePresets
import com.randompic.model.NoConstraint
import com.randompic.model.SessionState
import com.randompic.session.ClientPhase
import com.randompic.session.ClientSessionController
import com.randompic.session.HostSessionController
import com.randompic.session.LocalPlayer
import com.randompic.transport.nearby.MediaPayloadAssembler
import com.randompic.transport.nearby.NearbySessionTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.net.InetAddress
import java.net.URI
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/**
 * A whole game between a host and a guest, with the real session controllers, over the local Wi-Fi
 * transport on real sockets (issue #231): what two debug builds do once the tester chose it.
 */
class TcpGameTest {
    private val directory: File = Files.createTempDirectory("lan-game").toFile()
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * The controllers are not thread-safe: one thread at a time, like the main thread of the app. The
     * test reads their states there too, as the screens do: from elsewhere it could see a new round
     * before its photo.
     */
    private val main = Dispatchers.Default.limitedParallelism(1)
    private val screens = CoroutineScope(SupervisorJob() + main)

    private inner class Phone(name: String) {
        val received = File(directory, "$name-received")
        val platform = JvmLanPlatform(InetAddress.getLoopbackAddress(), 0, File(directory, "$name-staging"))
        val transport = NearbySessionTransport(
            newClient = { listener -> TcpNearbyClient(platform, JdkSessionCrypto(), listener, io) },
            assembler = MediaPayloadAssembler(JvmDirectoryMediaFiles(received)),
            scope = io
        )
    }

    @AfterTest
    fun cleanUp() {
        screens.cancel()
        io.cancel()
        directory.deleteRecursively()
    }

    @Test
    fun aHostAndAGuestPlayEveryRoundOverTheLocalNetwork() = runBlocking {
        withTimeout(60_000) { withContext(main) {
            val hostPhone = Phone("host")
            val guestPhone = Phone("guest")
            val clock = System::currentTimeMillis
            // No minimum of photos (decision D1 asks 50 per player): two photos each are enough here.
            val host = HostSessionController(
                hostPhone.transport, screens, LocalPlayer("alice", "Alice"), clock,
                mode = GameModePresets.Competitive.copy(importConstraint = NoConstraint)
            )
            val guest = ClientSessionController(guestPhone.transport, screens, LocalPlayer("bob", "Bob"), clock = clock)
            val photos = listOf("h1", "h2", "g1", "g2").withIndex().associate { (index, id) ->
                id to File(directory, "$id.png").apply { writeBytes(ByteArray(200_000) { (it * 31 + index).toByte() }) }
            }
            fun uris(owner: String) = photos.filterKeys { it.startsWith(owner) }.mapValues { it.value.toURI().toString() }

            host.start()
            guest.start()
            while (hostPhone.platform.boundPort == null) delay(10)
            // The JVM has no mDNS: the guest dials the host's address.
            guest.join("tcp:127.0.0.1:${hostPhone.platform.boundPort}")
            val atHost = host.state.first { it.pendingConnections.isNotEmpty() }.pendingConnections.single()
            val atGuest = guest.state.first { it.pendingConnection != null }.pendingConnection!!
            assertEquals(atHost.authenticationDigits, atGuest.authenticationDigits)
            host.acceptConnection(atHost.endpointId)
            guest.acceptConnection()
            guest.state.first { it.phase == ClientPhase.JOINED }

            host.addLocalMedia(uris("h"))
            guest.addLocalMedia(uris("g"))
            host.state.first { it.session.manifestSizes["bob"] == 2 }
            host.startGame()

            val shown = mutableSetOf<String>()
            repeat(photos.size) {
                val round = host.state.first { it.session.state == SessionState.IN_ROUND && it.session.currentRound?.isOpen == true }
                val mediaId = round.session.currentRound!!.mediaItemId
                val seen = guest.state.first { it.session?.currentRound?.mediaItemId == mediaId && it.session?.currentRound?.isOpen == true }
                val expected = photos.getValue(mediaId).readBytes()
                assertContentEquals(expected, File(URI(round.currentRoundUri!!)).readBytes())
                assertContentEquals(expected, File(URI(seen.currentRoundUri!!)).readBytes())
                shown += mediaId
                val owner = round.session.mediaOwners.getValue(mediaId)
                host.submitVote(owner)
                guest.submitVote(owner)
                host.state.first { it.session.state == SessionState.REVEAL }
                host.nextRound()
            }
            assertEquals(photos.keys, shown)
            guest.state.first { it.session?.state == SessionState.ENDED }

            host.close()
            guest.state.first { it.phase == ClientPhase.ENDED }
            hostPhone.platform.close()
            guestPhone.platform.close()
        } }
    }
}
