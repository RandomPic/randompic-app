package com.randompic.transport.tcp

/**
 * The cryptography of the TCP transport (issue #44, option c of decision D2), from each
 * platform's own library: the JDK's on Android and the JVM, CryptoKit on iOS. Nothing here is
 * written by hand: [SecureLink] only chains these primitives.
 *
 * Suite: ECDH on P-384 (on every Android version the app supports, unlike X25519, and in
 * CryptoKit), HKDF-SHA-256 and AES-256-GCM. Post-quantum ML-KEM is not on Android yet.
 */
interface SessionCrypto {

    /** A fresh P-384 key pair for one handshake. */
    fun newKeyPair(): EphemeralKeyPair

    /**
     * The ECDH shared secret of [own] and the peer's [peerPublicKey] (uncompressed X9.63 point,
     * 97 bytes), or null when that key is not a valid P-384 point.
     */
    fun agree(own: EphemeralKeyPair, peerPublicKey: ByteArray): ByteArray?

    fun sha256(data: ByteArray): ByteArray

    /** HKDF-SHA-256 (RFC 5869) of [secret], [length] bytes long. */
    fun hkdf(secret: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray

    /** AES-256-GCM: the ciphertext followed by its 16-byte tag. [nonce] is 12 bytes. */
    fun seal(key: ByteArray, nonce: ByteArray, plaintext: ByteArray): ByteArray

    /** The plaintext, or null when [sealed] was not sealed with this key and nonce, or was changed. */
    fun open(key: ByteArray, nonce: ByteArray, sealed: ByteArray): ByteArray?
}

/** A key pair whose private half stays with the platform. */
interface EphemeralKeyPair {
    /** Uncompressed X9.63 point: 0x04, then X and Y on 48 bytes each. */
    val publicKey: ByteArray
}
