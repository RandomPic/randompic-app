package com.randompic.transport.tcp

import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SecureLinkTest {
    private val crypto = JdkSessionCrypto()

    private suspend fun kotlinx.coroutines.CoroutineScope.connected(): Triple<SecureLink, SecureLink, Pair<InMemoryByteLink, InMemoryByteLink>> {
        val (guestEnd, hostEnd) = InMemoryByteLink.pair()
        val host = async { SecureLink.respond(hostEnd, crypto, "Host 📷") }
        val guest = SecureLink.initiate(guestEnd, crypto, "Zoé")
        return Triple(guest, host.await(), guestEnd to hostEnd)
    }

    @Test
    fun bothPhonesShowTheSameFourDigitsAndLearnEachOthersName() = runTest {
        val (guest, host) = connected()

        assertEquals(guest.verificationCode, host.verificationCode)
        assertTrue(Regex("[0-9]{4}").matches(guest.verificationCode))
        assertEquals("Host 📷", guest.peerName)
        assertEquals("Zoé", host.peerName)
    }

    @Test
    fun messagesCrossInBothDirectionsAndNothingTravelsInClear() = runTest {
        val (guest, host, ends) = connected()

        guest.send("secret photo id".encodeToByteArray())
        host.send(ByteArray(SecureLink.MAX_MESSAGE_BYTES) { 1 })

        assertContentEquals("secret photo id".encodeToByteArray(), host.receive())
        assertContentEquals(ByteArray(SecureLink.MAX_MESSAGE_BYTES) { 1 }, guest.receive())
        val wire = ends.first.written.fold(ByteArray(0)) { acc, chunk -> acc + chunk }
        assertTrue("secret photo id" !in wire.decodeToString())
    }

    @Test
    fun aMessageOverTheLimitIsNotSent() = runTest {
        val (guest, _) = connected()

        assertFailsWith<IllegalArgumentException> { guest.send(ByteArray(SecureLink.MAX_MESSAGE_BYTES + 1)) }
    }

    @Test
    fun aClosedLinkEndsTheMessages() = runTest {
        val (guest, host) = connected()

        guest.close()

        assertNull(host.receive())
    }

    @Test
    fun aChangedFrameClosesTheLink() = runTest {
        val (guest, host, ends) = connected()
        guest.send("hello".encodeToByteArray())
        val frame = ends.first.written.last()
        host.receive()

        ends.first.inject(frame.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() })

        assertFailsWith<SecureLinkException> { host.receive() }
    }

    @Test
    fun aReplayedFrameClosesTheLink() = runTest {
        val (guest, host, ends) = connected()
        guest.send("vote".encodeToByteArray())
        host.receive()

        ends.first.inject(ends.first.written.last())

        assertFailsWith<SecureLinkException> { host.receive() }
    }

    @Test
    fun aFrameLongerThanTheLimitIsRefusedBeforeItIsRead() = runTest {
        val (_, host, ends) = connected()

        ends.first.inject(byteArrayOf(0x7F, 0, 0, 0))

        assertFailsWith<SecureLinkException> { host.receive() }
    }

    @Test
    fun aRevealedKeyThatDoesNotMatchItsCommitmentIsRefused() = runTest {
        val (attacker, hostEnd) = InMemoryByteLink.pair()
        val host = async { runCatching { SecureLink.respond(hostEnd, crypto, "Host") } }
        val committed = crypto.newKeyPair()
        val revealed = crypto.newKeyPair()

        attacker.inject(frame(byteArrayOf(SecureLink.VERSION, 1) + crypto.sha256(committed.publicKey)))
        attacker.readExactly(4 + 2 + 97 + 4)
        attacker.inject(frame(byteArrayOf(SecureLink.VERSION, 3) + revealed.publicKey))

        assertTrue(host.await().exceptionOrNull() is SecureLinkException)
    }

    @Test
    fun anotherProtocolVersionIsRefused() = runTest {
        val (attacker, hostEnd) = InMemoryByteLink.pair()
        val host = async { runCatching { SecureLink.respond(hostEnd, crypto, "Host") } }

        attacker.inject(frame(byteArrayOf(2, 1) + ByteArray(32)))

        assertTrue(host.await().exceptionOrNull() is SecureLinkException)
    }

    @Test
    fun aFrameFromAnotherConnectionDoesNotOpen() = runTest {
        val (first, _, firstEnds) = connected()
        val (_, secondHost, secondEnds) = connected()
        first.send("a".encodeToByteArray())

        secondEnds.first.inject(firstEnds.first.written.last())

        assertFailsWith<SecureLinkException> { secondHost.receive() }
    }

    private fun frame(payload: ByteArray): ByteArray =
        ByteArray(4) { index -> (payload.size ushr (24 - 8 * index)).toByte() } + payload
}
