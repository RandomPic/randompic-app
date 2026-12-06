package com.randompic.protocol

import kotlinx.serialization.json.Json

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
     * an unknown message type, a missing field or a [PROTOCOL_VERSION] other than this build's.
     * Callers must treat null as "drop the message". Never throws on peer input.
     */
    fun decode(bytes: ByteArray): NetMessage? {
        val envelope = try {
            json.decodeFromString(Envelope.serializer(), bytes.decodeToString(throwOnInvalidSequence = true))
        } catch (e: Exception) {
            // Bytes come from another device: whatever the decoder throws means "drop it".
            return null
        }
        return envelope.message.takeIf { envelope.protocolVersion == PROTOCOL_VERSION }
    }
}
