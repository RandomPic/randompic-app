package com.randompic.transport.tcp

import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * [SessionCrypto] over the JDK's providers. The same APIs exist on Android from API 26, the app's
 * minimum, so the Android app can use the same code (issue #44).
 */
class JdkSessionCrypto : SessionCrypto {

    private class JdkKeyPair(val pair: KeyPair) : EphemeralKeyPair {
        override val publicKey: ByteArray = encode(pair.public as ECPublicKey)
    }

    override fun newKeyPair(): EphemeralKeyPair {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp384r1"))
        return JdkKeyPair(generator.generateKeyPair())
    }

    override fun agree(own: EphemeralKeyPair, peerPublicKey: ByteArray): ByteArray? {
        val pair = (own as JdkKeyPair).pair
        if (peerPublicKey.size != PUBLIC_KEY_BYTES || peerPublicKey[0] != 0x04.toByte()) return null
        return try {
            val params = (pair.public as ECPublicKey).params
            val point = ECPoint(
                BigInteger(1, peerPublicKey.copyOfRange(1, 1 + COORDINATE_BYTES)),
                BigInteger(1, peerPublicKey.copyOfRange(1 + COORDINATE_BYTES, PUBLIC_KEY_BYTES))
            )
            val peer = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, params))
            KeyAgreement.getInstance("ECDH").run {
                init(pair.private)
                doPhase(peer, true)
                generateSecret()
            }
        } catch (e: java.security.GeneralSecurityException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    override fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    override fun hkdf(secret: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..255 * 32) { "HKDF length $length" }
        val pseudoRandomKey = hmac(if (salt.isEmpty()) ByteArray(32) else salt, secret)
        val output = ByteArray(length)
        var block = ByteArray(0)
        var filled = 0
        var counter = 1
        while (filled < length) {
            block = hmac(pseudoRandomKey, block + info + byteArrayOf(counter.toByte()))
            val count = minOf(block.size, length - filled)
            block.copyInto(output, filled, 0, count)
            filled += count
            counter++
        }
        return output
    }

    override fun seal(key: ByteArray, nonce: ByteArray, plaintext: ByteArray): ByteArray =
        cipher(Cipher.ENCRYPT_MODE, key, nonce).doFinal(plaintext)

    override fun open(key: ByteArray, nonce: ByteArray, sealed: ByteArray): ByteArray? =
        try {
            cipher(Cipher.DECRYPT_MODE, key, nonce).doFinal(sealed)
        } catch (e: AEADBadTagException) {
            null
        }

    private fun cipher(mode: Int, key: ByteArray, nonce: ByteArray): Cipher {
        require(key.size == 32 && nonce.size == 12) { "AES-256-GCM needs a 32-byte key and a 12-byte nonce" }
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        }
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            doFinal(data)
        }

    private companion object {
        fun encode(key: ECPublicKey): ByteArray =
            byteArrayOf(0x04) + fixed(key.w.affineX) + fixed(key.w.affineY)

        const val COORDINATE_BYTES = 48
        const val PUBLIC_KEY_BYTES = 1 + 2 * COORDINATE_BYTES

        /** A coordinate on exactly 48 bytes: BigInteger adds a sign byte or drops leading zeros. */
        fun fixed(value: BigInteger): ByteArray {
            val bytes = value.toByteArray().takeLast(COORDINATE_BYTES).toByteArray()
            return ByteArray(COORDINATE_BYTES - bytes.size) + bytes
        }
    }
}
