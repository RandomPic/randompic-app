package com.randompic.protocol

import kotlinx.serialization.json.Json

/**
 * The largest message, in bytes, any transport carries: Nearby Connections caps a BYTES payload
 * at 32 KiB (`ConnectionsClient.MAX_BYTES_DATA_SIZE`), and the protocol keeps to the smallest
 * platform. Bigger input is dropped before it is parsed (audit S10).
 */
const val MAX_MESSAGE_BYTES: Int = 32 * 1024

/**
 * Encodes and decodes [NetMessage] as UTF-8 JSON bytes, the payload every transport carries.
 * The exact bytes are pinned by `protocol/vectors/`.
 */
object ProtocolCodec {

    private val json = Json {
        ignoreUnknownKeys = true
        classDiscriminator = "t"
        encodeDefaults = true
    }

    fun encode(message: NetMessage): ByteArray =
        json.encodeToString(Envelope.serializer(), Envelope(message = message)).encodeToByteArray()

    /**
     * Returns null for anything this build cannot safely interpret: invalid UTF-8, malformed JSON,
     * an unknown message type, a missing field, a [PROTOCOL_VERSION] other than this build's, or
     * more than [MAX_MESSAGE_BYTES]. Callers must treat null as "drop the message". Never throws on
     * peer input.
     */
    fun decode(bytes: ByteArray): NetMessage? {
        if (bytes.size > MAX_MESSAGE_BYTES) return null
        val envelope = try {
            json.decodeFromString(Envelope.serializer(), bytes.decodeToString(throwOnInvalidSequence = true))
        } catch (e: Exception) {
            // Bytes come from another device: whatever the decoder throws means "drop it".
            return null
        }
        return envelope.message.takeIf { envelope.protocolVersion == PROTOCOL_VERSION }
    }
}
