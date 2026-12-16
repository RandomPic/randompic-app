package com.randompic.protocol

import com.randompic.model.GameMode
import com.randompic.model.NoConstraint
import com.randompic.model.Player
import com.randompic.model.PointScoring
import com.randompic.model.Session
import com.randompic.model.SessionState
import com.randompic.model.SingleSession
import com.randompic.model.SpeedBonus
import com.randompic.model.TimedReveal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Ported from the prototype's `ProtocolCodecTest` (legacy-v0), plus the rejection cases. */
class ProtocolCodecTest {

    private val mode = GameMode(
        name = "Speed",
        scoringStrategy = PointScoring(speedBonus = SpeedBonus(maxPoints = 4, decayIntervalMs = 2_000)),
        importConstraint = NoConstraint,
        sessionStructure = SingleSession,
        revealPolicy = TimedReveal(15_000)
    )

    private fun roundTrip(message: NetMessage): NetMessage? =
        ProtocolCodec.decode(ProtocolCodec.encode(message))

    private fun decodeText(text: String): NetMessage? = ProtocolCodec.decode(text.encodeToByteArray())

    @Test
    fun helloRoundTrips() {
        val message = NetMessage.Hello("p1", "Alice", isHost = true)
        assertEquals(message, roundTrip(message))
    }

    @Test
    fun votePreservesTheVotersOwnTimestamp() {
        val message = NetMessage.VoteCast("p2", elapsedMs = 123L)
        assertEquals(message, roundTrip(message))
    }

    @Test
    fun mediaHeaderRoundTrips() {
        val message = NetMessage.MediaHeader("m1", payloadId = -42L)
        assertEquals(message, roundTrip(message))
    }

    @Test
    fun anEmptyManifestStaysEmpty() {
        // The old "MANIFEST:" + join(",") format decoded an empty list back as [""].
        val message = NetMessage.Manifest(emptyList())
        val decoded = assertIs<NetMessage.Manifest>(roundTrip(message))
        assertTrue(decoded.mediaIds.isEmpty())
    }

    @Test
    fun fullSessionSnapshotSurvivesTheWire() {
        val session = Session(
            id = "s1",
            hostId = "p1",
            mode = mode.copy(scoringStrategy = PointScoring()),
            players = listOf(
                Player("p1", "Alice", "local", isHost = true),
                Player("p2", "Bob", "e2", isHost = false)
            ),
            pickPool = listOf("m1", "m2"),
            mediaOwners = mapOf("m1" to "p1", "m2" to "p2"),
            manifestSizes = mapOf("p1" to 1, "p2" to 1),
            playedItemIds = setOf("m1"),
            scores = mapOf("p2" to 3),
            state = SessionState.IN_ROUND
        )
        val decoded = assertIs<NetMessage.StateSnapshot>(roundTrip(NetMessage.StateSnapshot(session)))
        assertEquals(session, decoded.session)
    }

    @Test
    fun sealedScoringStrategiesKeepTheirConcreteType() {
        val decoded = assertIs<NetMessage.ModeChanged>(roundTrip(NetMessage.ModeChanged(mode)))
        assertEquals(mode.scoringStrategy, assertIs<PointScoring>(decoded.mode.scoringStrategy))
        assertEquals(TimedReveal(15_000), decoded.mode.revealPolicy)
    }

    @Test
    fun nonAsciiAndEscapedTextSurvivesTheWire() {
        val message = NetMessage.Bye("Zoé \"left\" \\ 🎉\n")
        assertEquals(message, roundTrip(message))
    }

    @Test
    fun garbageIsDroppedRatherThanThrowing() {
        assertNull(decodeText("not json"))
        assertNull(ProtocolCodec.decode(ByteArray(0)))
    }

    @Test
    fun aMismatchedProtocolVersionIsDropped() {
        val foreign =
            """{"protocolVersion":999,"message":{"t":"hello","playerId":"p","displayName":"d","isHost":false}}"""
        assertNull(decodeText(foreign))
    }

    @Test
    fun theCurrentProtocolVersionIsAccepted() {
        val current =
            """{"protocolVersion":$PROTOCOL_VERSION,"message":{"t":"hello","playerId":"p","displayName":"d","isHost":false}}"""
        assertEquals(NetMessage.Hello("p", "d", isHost = false), decodeText(current))
    }

    @Test
    fun anEnvelopeWithoutAVersionIsDropped() {
        // The prototype read a missing version as the current one; a versionless envelope is malformed.
        assertNull(decodeText("""{"message":{"t":"hello","playerId":"p","displayName":"d","isHost":false}}"""))
    }

    @Test
    fun anUnknownMessageTypeIsDropped() {
        assertNull(decodeText("""{"protocolVersion":$PROTOCOL_VERSION,"message":{"t":"teleport","to":"p1"}}"""))
    }

    @Test
    fun aMessageWithAMissingFieldIsDropped() {
        assertNull(decodeText("""{"protocolVersion":$PROTOCOL_VERSION,"message":{"t":"hello","playerId":"p","isHost":false}}"""))
    }

    @Test
    fun aFieldOfTheWrongTypeIsDropped() {
        assertNull(
            decodeText(
                """{"protocolVersion":$PROTOCOL_VERSION,"message":{"t":"hello","playerId":"p","displayName":"d","isHost":"yes"}}"""
            )
        )
    }

    @Test
    fun invalidUtf8IsDroppedInsteadOfBeingReplaced() {
        val prefix = """{"protocolVersion":$PROTOCOL_VERSION,"message":{"t":"bye","reason":"""".encodeToByteArray()
        val suffix = "\"}}".encodeToByteArray()
        val bytes = prefix + byteArrayOf(0xFF.toByte()) + suffix
        assertNull(ProtocolCodec.decode(bytes))
    }

    @Test
    fun trailingBytesAfterTheEnvelopeAreDropped() {
        val valid = ProtocolCodec.encode(NetMessage.Bye("done"))
        assertNotNull(ProtocolCodec.decode(valid))
        assertNull(ProtocolCodec.decode(valid + "x".encodeToByteArray()))
    }

    @Test
    fun unknownKeysAreIgnoredAsInThePrototype() {
        val withExtra =
            """{"protocolVersion":$PROTOCOL_VERSION,"message":{"t":"bye","reason":"r","extra":1},"padding":true}"""
        assertEquals(NetMessage.Bye("r"), decodeText(withExtra))
    }

    @Test
    fun theEnvelopeCarriesTheVersionFirst() {
        val text = ProtocolCodec.encode(NetMessage.RequestMedia("m1")).decodeToString()
        assertTrue(text.startsWith("""{"protocolVersion":$PROTOCOL_VERSION,"message":{"t":"request_media""""), text)
    }

    @Test
    fun aMessageOverTheSizeLimitIsDroppedUnread() {
        // A manifest of 2,000 ids: valid JSON, but over what any transport carries (audit S10).
        val huge = ProtocolCodec.encode(NetMessage.Manifest((1..2_000).map { "media-$it-0000-0000-0000" }))
        assertTrue(huge.size > MAX_MESSAGE_BYTES)

        assertNull(ProtocolCodec.decode(huge))
    }

    @Test
    fun aMessageJustUnderTheLimitIsRead() {
        val ids = mutableListOf<String>()
        while (ProtocolCodec.encode(NetMessage.Manifest(ids + "x".repeat(30))).size <= MAX_MESSAGE_BYTES) ids += "x".repeat(30)
        val bytes = ProtocolCodec.encode(NetMessage.Manifest(ids))
        assertTrue(bytes.size <= MAX_MESSAGE_BYTES)

        assertEquals(NetMessage.Manifest(ids), ProtocolCodec.decode(bytes))
    }
}
