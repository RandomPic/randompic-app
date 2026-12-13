package com.randompic.transport.tcp

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The handshake or the link broke a rule: wrong version, bad key, changed or replayed frame. */
class SecureLinkException(message: String) : Exception(message)

/**
 * An encrypted, authenticated [ByteLink] between two phones, with the code both users compare
 * (issue #44). Nothing goes in clear after the three handshake frames.
 *
 * Handshake, with a commitment so that a man in the middle gets a single 1-in-10 000 guess at
 * the code (as with Bluetooth's numeric comparison), and cannot try keys until codes match:
 * 1. the initiator sends SHA-256 of its public key, and its name;
 * 2. the responder sends its public key, and its name;
 * 3. the initiator sends its public key, which must match the hash.
 *
 * Both then derive, from the ECDH secret and a hash of everything exchanged, one AES-GCM key per
 * direction and the 4-digit [verificationCode]. Each frame's nonce is its number in its
 * direction: a dropped, replayed or reordered frame fails to open, and closes the link.
 *
 * Frames are a 4-byte big-endian length, then that many bytes, at most [MAX_FRAME_BYTES].
 */
class SecureLink private constructor(
    private val link: ByteLink,
    private val crypto: SessionCrypto,
    private val sendKey: ByteArray,
    private val receiveKey: ByteArray,
    /** The name the peer gave in the handshake, at most [MAX_NAME_BYTES] of UTF-8. */
    val peerName: String,
    /** Four digits, the same on both phones only when no one sits between them. */
    val verificationCode: String
) {
    private val sendLock = Mutex()
    private var sent = 0L
    private var received = 0L

    /** Encrypts and sends one message of at most [MAX_MESSAGE_BYTES]. Safe to call concurrently. */
    suspend fun send(message: ByteArray) {
        require(message.size <= MAX_MESSAGE_BYTES) { "message of ${message.size} bytes" }
        sendLock.withLock {
            writeFrame(link, crypto.seal(sendKey, nonce(sent++), message))
        }
    }

    /** The next message, or null when the peer closed the link. A single reader calls it. */
    suspend fun receive(): ByteArray? {
        val sealed = readFrame(link) ?: return null
        return crypto.open(receiveKey, nonce(received++), sealed)
            ?: throw SecureLinkException("frame ${received - 1} failed authentication")
    }

    fun close() = link.close()

    companion object {
        const val VERSION: Byte = 1
        const val MAX_NAME_BYTES = 256
        const val MAX_MESSAGE_BYTES = 64 * 1024
        const val MAX_FRAME_BYTES = MAX_MESSAGE_BYTES + 16

        private const val COMMIT: Byte = 1
        private const val KEY: Byte = 2
        private const val REVEAL: Byte = 3
        private const val PUBLIC_KEY_BYTES = 97
        private const val HASH_BYTES = 32
        private val LABEL = "randompic-tcp-v1".encodeToByteArray()

        /** The side that asked for the connection. */
        suspend fun initiate(link: ByteLink, crypto: SessionCrypto, ownName: String): SecureLink {
            val keys = crypto.newKeyPair()
            val commit = crypto.sha256(keys.publicKey)
            val name = nameBytes(ownName)
            writeFrame(link, byteArrayOf(VERSION, COMMIT) + commit + name)

            val answer = expect(link, KEY, minSize = PUBLIC_KEY_BYTES)
            val peerKey = answer.copyOfRange(0, PUBLIC_KEY_BYTES)
            val peerName = answer.copyOfRange(PUBLIC_KEY_BYTES, answer.size)
            writeFrame(link, byteArrayOf(VERSION, REVEAL) + keys.publicKey)

            val secret = crypto.agree(keys, peerKey) ?: throw SecureLinkException("invalid peer key")
            val transcript = transcript(crypto, commit, peerKey, keys.publicKey, name, peerName)
            return derive(link, crypto, secret, transcript, peerName, initiator = true)
        }

        /**
         * The side that accepted an incoming TCP connection. [onSendingKey] is called just before
         * this side's key goes out: from then on, the initiator may work out the code, even if it
         * never reveals its own key (issue #172). A write that fails halfway may still deliver it.
         */
        suspend fun respond(link: ByteLink, crypto: SessionCrypto, ownName: String, onSendingKey: () -> Unit = {}): SecureLink {
            val hello = expect(link, COMMIT, minSize = HASH_BYTES)
            val commit = hello.copyOfRange(0, HASH_BYTES)
            val peerName = hello.copyOfRange(HASH_BYTES, hello.size)
            val keys = crypto.newKeyPair()
            val name = nameBytes(ownName)
            onSendingKey()
            writeFrame(link, byteArrayOf(VERSION, KEY) + keys.publicKey + name)

            val peerKey = expect(link, REVEAL, minSize = PUBLIC_KEY_BYTES)
            if (peerKey.size != PUBLIC_KEY_BYTES || !crypto.sha256(peerKey).contentEquals(commit)) {
                throw SecureLinkException("revealed key does not match its commitment")
            }
            val secret = crypto.agree(keys, peerKey) ?: throw SecureLinkException("invalid peer key")
            val transcript = transcript(crypto, commit, keys.publicKey, peerKey, peerName, name)
            return derive(link, crypto, secret, transcript, peerName, initiator = false)
        }

        private fun derive(
            link: ByteLink,
            crypto: SessionCrypto,
            secret: ByteArray,
            transcript: ByteArray,
            peerNameBytes: ByteArray,
            initiator: Boolean
        ): SecureLink {
            val keys = crypto.hkdf(secret, transcript, LABEL + " keys".encodeToByteArray(), 64)
            val toResponder = keys.copyOfRange(0, 32)
            val toInitiator = keys.copyOfRange(32, 64)
            val code = crypto.hkdf(secret, transcript, LABEL + " code".encodeToByteArray(), 4)
            val number = code.fold(0L) { acc, byte -> (acc shl 8) or (byte.toLong() and 0xFF) } % 10_000
            return SecureLink(
                link = link,
                crypto = crypto,
                sendKey = if (initiator) toResponder else toInitiator,
                receiveKey = if (initiator) toInitiator else toResponder,
                peerName = peerNameBytes.decodeToString(),
                verificationCode = number.toString().padStart(4, '0')
            )
        }

        /** Everything both sides saw, each field length-prefixed so no two transcripts collide. */
        private fun transcript(
            crypto: SessionCrypto,
            commit: ByteArray,
            responderKey: ByteArray,
            initiatorKey: ByteArray,
            initiatorName: ByteArray,
            responderName: ByteArray
        ): ByteArray {
            val fields = listOf(LABEL, commit, responderKey, initiatorKey, initiatorName, responderName)
            return crypto.sha256(fields.fold(ByteArray(0)) { acc, field -> acc + intBytes(field.size) + field })
        }

        private fun nameBytes(name: String): ByteArray {
            val bytes = name.encodeToByteArray()
            require(bytes.size <= MAX_NAME_BYTES) { "name of ${bytes.size} bytes" }
            return bytes
        }

        private suspend fun expect(link: ByteLink, type: Byte, minSize: Int): ByteArray {
            val frame = readFrame(link) ?: throw SecureLinkException("link closed during the handshake")
            if (frame.size < 2 || frame[0] != VERSION) throw SecureLinkException("unsupported handshake version")
            if (frame[1] != type) throw SecureLinkException("expected handshake frame $type, got ${frame[1]}")
            val body = frame.copyOfRange(2, frame.size)
            if (body.size < minSize || body.size > minSize + MAX_NAME_BYTES) {
                throw SecureLinkException("handshake frame $type of ${body.size} bytes")
            }
            return body
        }

        private fun nonce(counter: Long): ByteArray =
            ByteArray(4) + ByteArray(8) { index -> (counter ushr (56 - 8 * index)).toByte() }

        private fun intBytes(value: Int): ByteArray = ByteArray(4) { index -> (value ushr (24 - 8 * index)).toByte() }

        private suspend fun writeFrame(link: ByteLink, payload: ByteArray) {
            link.write(intBytes(payload.size) + payload)
        }

        private suspend fun readFrame(link: ByteLink): ByteArray? {
            val header = link.readExactly(4) ?: return null
            val size = header.fold(0) { acc, byte -> (acc shl 8) or (byte.toInt() and 0xFF) }
            if (size < 0 || size > MAX_FRAME_BYTES) throw SecureLinkException("frame of $size bytes")
            return link.readExactly(size) ?: throw SecureLinkException("link closed inside a frame")
        }
    }
}
