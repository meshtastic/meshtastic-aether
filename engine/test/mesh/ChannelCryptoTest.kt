package org.meshtastic.aether.mesh

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun hex(s: String): ByteArray = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

class ChannelCryptoTest {
    // FIPS-197 appendix C.1: a wrong S-box, key schedule or MixColumns changes the block.
    @Test
    fun `AES-128 encrypts the FIPS-197 example block`() {
        val out = ByteArray(16)
        Aes(hex("000102030405060708090a0b0c0d0e0f")).encryptBlock(hex("00112233445566778899aabbccddeeff"), out)
        assertContentEquals(hex("69c4e0d86a7b0430d8cdb78070b4c55a"), out)
    }

    // FIPS-197 appendix C.3: the AES-256 schedule has the extra SubWord every fourth word.
    @Test
    fun `AES-256 encrypts the FIPS-197 example block`() {
        val out = ByteArray(16)
        val key = hex("000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f")
        Aes(key).encryptBlock(hex("00112233445566778899aabbccddeeff"), out)
        assertContentEquals(hex("8ea2b7ca516745bfeafc49904b496089"), out)
    }

    // NIST SP 800-38A F.5.1: the second block's counter carries out of the last byte.
    @Test
    fun `AES-CTR matches the SP 800-38A example across a counter carry`() {
        val out = aesCtr(
            hex("2b7e151628aed2a6abf7158809cf4f3c"),
            hex("f0f1f2f3f4f5f6f7f8f9fafbfcfdfeff"),
            hex("6bc1bee22e409f96e93d7e117393172aae2d8a571e03ac9c9eb76fac45af8e51"),
        )
        assertContentEquals(hex("874d6191b620e3261bef6864990db6ce9806f66b7970fdff8617187bb9fffdff"), out)
    }

    @Test
    fun `a partial last block uses only as much keystream as it needs`() {
        val key = hex("2b7e151628aed2a6abf7158809cf4f3c")
        val ctr = hex("f0f1f2f3f4f5f6f7f8f9fafbfcfdfeff")
        assertContentEquals(hex("874d6191b6"), aesCtr(key, ctr, hex("6bc1bee22e")))
    }

    // The firmware's default PSK is AQ==, and PSK n uses the default key with its last byte raised by n - 1.
    @Test
    fun `a one-byte PSK expands to the default key or a numbered variant of it`() {
        assertContentEquals(hex("d4f1bb3a20290759f0bcffabcf4e6901"), ChannelKeys.parse("AQ=="))
        assertContentEquals(hex("d4f1bb3a20290759f0bcffabcf4e6902"), ChannelKeys.parse("Ag=="))
        assertNull(ChannelKeys.parse("AA=="), "PSK 0 means no encryption")
    }

    @Test
    fun `full keys are taken as typed and short ones are zero-padded`() {
        assertContentEquals(hex("d4f1bb3a20290759f0bcffabcf4e6901"), ChannelKeys.parse("1PG7OiApB1nwvP+rz05pAQ=="))
        assertEquals(32, ChannelKeys.parse("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")?.size)
        assertContentEquals(hex("01020000000000000000000000000000"), ChannelKeys.parse("AQI="))
        assertNull(ChannelKeys.parse("not base64!"))
        assertNull(ChannelKeys.parse(""))
    }

    @Test
    fun `a blank PSK is valid and an unreadable one is not`() {
        assertTrue(ChannelKeys.isValid(" "))
        assertTrue(ChannelKeys.isValid("AQ"), "padding is optional")
        assertFalse(ChannelKeys.isValid("%%"))
    }

    // LongFast on the default key is channel hash 8, the value every LongFast packet carries on the air.
    @Test
    fun `LongFast on the default key hashes to 8`() {
        assertEquals(8, ChannelKeys.hash("LongFast", ChannelKeys.DEFAULT))
    }

    // CryptoEngine::initNonce: packet id as a 64-bit little-endian number, then the sender little-endian.
    @Test
    fun `the nonce is the packet id then the sender both little-endian`() {
        assertContentEquals(hex("78563412000000000dd0feca00000000"), packetNonce(0x12345678L, 0xCAFED00DL))
    }
}
