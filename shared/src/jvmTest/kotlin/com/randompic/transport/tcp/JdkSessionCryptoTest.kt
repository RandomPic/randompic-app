package com.randompic.transport.tcp

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class JdkSessionCryptoTest {
    private val crypto = JdkSessionCrypto()

    @Test
    fun hkdfMatchesTheFirstTestCaseOfRfc5869() {
        val okm = crypto.hkdf(
            secret = hex("0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b"),
            salt = hex("000102030405060708090a0b0c"),
            info = hex("f0f1f2f3f4f5f6f7f8f9"),
            length = 42
        )
        assertContentEquals(
            hex("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"),
            okm
        )
    }

    @Test
    fun bothSidesOfAnExchangeGetTheSameSecret() {
        val alice = crypto.newKeyPair()
        val bob = crypto.newKeyPair()

        val secret = assertNotNull(crypto.agree(alice, bob.publicKey))
        assertContentEquals(secret, crypto.agree(bob, alice.publicKey))
        assertEquals(97, alice.publicKey.size)
        assertEquals(0x04, alice.publicKey[0].toInt())
    }

    @Test
    fun aKeyThatIsNotAPointOfTheCurveIsRefused() {
        val own = crypto.newKeyPair()
        val offCurve = own.publicKey.copyOf().also { it[96] = (it[96] + 1).toByte() }

        assertNull(crypto.agree(own, offCurve))
        assertNull(crypto.agree(own, own.publicKey.copyOf(65)))
        assertNull(crypto.agree(own, ByteArray(97)))
    }

    @Test
    fun aSealedMessageOpensOnlyUnchangedAndWithItsKeyAndNonce() {
        val key = ByteArray(32) { it.toByte() }
        val nonce = ByteArray(12) { 7 }
        val sealed = crypto.seal(key, nonce, "photo".encodeToByteArray())

        assertContentEquals("photo".encodeToByteArray(), crypto.open(key, nonce, sealed))
        assertNull(crypto.open(key, nonce, sealed.copyOf().also { it[0] = (it[0] + 1).toByte() }))
        assertNull(crypto.open(key, ByteArray(12), sealed))
        assertNull(crypto.open(ByteArray(32), nonce, sealed))
    }

    private fun hex(value: String): ByteArray = value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
