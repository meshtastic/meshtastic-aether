package org.meshtastic.aether.mesh

import kotlin.io.encoding.Base64

/** Bytes in an AES block, and in an AES-CTR counter block. */
private const val BLOCK = 16

/** Bytes in an AES-128 key. */
private const val AES128_KEY = 16

/** Bytes in an AES-256 key. */
private const val AES256_KEY = 32

private const val BYTE_MASK = 0xFF
private const val BITS_PER_BYTE = 8

/** Bytes in a 32-bit word: a node number or packet id. */
private const val WORD_BYTES = 4

/**
 * The AES block cipher (FIPS-197), encryption direction only, for AES-CTR. Written here because the app takes no
 * crypto library and the browser target has no synchronous AES. [key] is 16 or 32 bytes (AES-128 or AES-256).
 */
internal class Aes(key: ByteArray) {
    private val rounds: Int
    private val roundKeys: IntArray

    init {
        require(key.size == AES128_KEY || key.size == AES256_KEY) { "AES key must be 16 or 32 bytes" }
        val nk = key.size / WORD_BYTES
        rounds = nk + ROUNDS_OVER_KEY_WORDS
        roundKeys = expandKey(key, nk, rounds)
    }

    /** Encrypts the 16 bytes of [input] into [out]. */
    fun encryptBlock(input: ByteArray, out: ByteArray) {
        val s = IntArray(BLOCK) { input[it].toInt() and BYTE_MASK }
        addRoundKey(s, 0)
        for (round in 1 until rounds) {
            subBytes(s)
            shiftRows(s)
            mixColumns(s)
            addRoundKey(s, round)
        }
        subBytes(s)
        shiftRows(s)
        addRoundKey(s, rounds)
        for (i in 0 until BLOCK) out[i] = s[i].toByte()
    }

    /** XORs round [round]'s four key words into the column-major state, each word's high byte into row 0. */
    private fun addRoundKey(s: IntArray, round: Int) {
        for (c in 0 until WORD_BYTES) {
            val w = roundKeys[round * WORD_BYTES + c]
            for (r in 0 until WORD_BYTES) s[c * WORD_BYTES + r] = s[c * WORD_BYTES + r] xor byteOf(w, r)
        }
    }

    private companion object {
        /** Nr = Nk + 6: 10 rounds for AES-128, 14 for AES-256. */
        const val ROUNDS_OVER_KEY_WORDS = 6

        /** x^8 + x^4 + x^3 + x + 1, the field's reduction once x^8 is dropped. */
        const val REDUCTION = 0x1B
        const val HIGH_BIT = 0x80

        /** FIPS-197 figure 7. */
        val SBOX: IntArray = intArrayOf(
            0x63, 0x7c, 0x77, 0x7b, 0xf2, 0x6b, 0x6f, 0xc5, 0x30, 0x01, 0x67, 0x2b, 0xfe, 0xd7, 0xab, 0x76,
            0xca, 0x82, 0xc9, 0x7d, 0xfa, 0x59, 0x47, 0xf0, 0xad, 0xd4, 0xa2, 0xaf, 0x9c, 0xa4, 0x72, 0xc0,
            0xb7, 0xfd, 0x93, 0x26, 0x36, 0x3f, 0xf7, 0xcc, 0x34, 0xa5, 0xe5, 0xf1, 0x71, 0xd8, 0x31, 0x15,
            0x04, 0xc7, 0x23, 0xc3, 0x18, 0x96, 0x05, 0x9a, 0x07, 0x12, 0x80, 0xe2, 0xeb, 0x27, 0xb2, 0x75,
            0x09, 0x83, 0x2c, 0x1a, 0x1b, 0x6e, 0x5a, 0xa0, 0x52, 0x3b, 0xd6, 0xb3, 0x29, 0xe3, 0x2f, 0x84,
            0x53, 0xd1, 0x00, 0xed, 0x20, 0xfc, 0xb1, 0x5b, 0x6a, 0xcb, 0xbe, 0x39, 0x4a, 0x4c, 0x58, 0xcf,
            0xd0, 0xef, 0xaa, 0xfb, 0x43, 0x4d, 0x33, 0x85, 0x45, 0xf9, 0x02, 0x7f, 0x50, 0x3c, 0x9f, 0xa8,
            0x51, 0xa3, 0x40, 0x8f, 0x92, 0x9d, 0x38, 0xf5, 0xbc, 0xb6, 0xda, 0x21, 0x10, 0xff, 0xf3, 0xd2,
            0xcd, 0x0c, 0x13, 0xec, 0x5f, 0x97, 0x44, 0x17, 0xc4, 0xa7, 0x7e, 0x3d, 0x64, 0x5d, 0x19, 0x73,
            0x60, 0x81, 0x4f, 0xdc, 0x22, 0x2a, 0x90, 0x88, 0x46, 0xee, 0xb8, 0x14, 0xde, 0x5e, 0x0b, 0xdb,
            0xe0, 0x32, 0x3a, 0x0a, 0x49, 0x06, 0x24, 0x5c, 0xc2, 0xd3, 0xac, 0x62, 0x91, 0x95, 0xe4, 0x79,
            0xe7, 0xc8, 0x37, 0x6d, 0x8d, 0xd5, 0x4e, 0xa9, 0x6c, 0x56, 0xf4, 0xea, 0x65, 0x7a, 0xae, 0x08,
            0xba, 0x78, 0x25, 0x2e, 0x1c, 0xa6, 0xb4, 0xc6, 0xe8, 0xdd, 0x74, 0x1f, 0x4b, 0xbd, 0x8b, 0x8a,
            0x70, 0x3e, 0xb5, 0x66, 0x48, 0x03, 0xf6, 0x0e, 0x61, 0x35, 0x57, 0xb9, 0x86, 0xc1, 0x1d, 0x9e,
            0xe1, 0xf8, 0x98, 0x11, 0x69, 0xd9, 0x8e, 0x94, 0x9b, 0x1e, 0x87, 0xe9, 0xce, 0x55, 0x28, 0xdf,
            0x8c, 0xa1, 0x89, 0x0d, 0xbf, 0xe6, 0x42, 0x68, 0x41, 0x99, 0x2d, 0x0f, 0xb0, 0x54, 0xbb, 0x16,
        )

        /** Byte [index] of [w], counted from its most significant byte. */
        fun byteOf(w: Int, index: Int): Int = (w ushr ((WORD_BYTES - 1 - index) * BITS_PER_BYTE)) and BYTE_MASK

        /** A word from the four bytes [byte] gives, most significant first. */
        inline fun word(byte: (Int) -> Int): Int =
            (0 until WORD_BYTES).fold(0) { acc, i -> (acc shl BITS_PER_BYTE) or byte(i) }

        /** Multiplication by x in GF(2^8). */
        fun xtime(x: Int): Int = ((x shl 1) xor (if (x and HIGH_BIT != 0) REDUCTION else 0)) and BYTE_MASK

        fun subWord(w: Int): Int =
            word { SBOX[byteOf(w, it)] }

        fun rotWord(w: Int): Int = (w shl BITS_PER_BYTE) or (w ushr ((WORD_BYTES - 1) * BITS_PER_BYTE))

        /** FIPS-197 section 5.2. */
        fun expandKey(key: ByteArray, nk: Int, rounds: Int): IntArray {
            val w = IntArray(WORD_BYTES * (rounds + 1))
            for (i in 0 until nk) {
                val b = WORD_BYTES * i
                w[i] = word { key[b + it].toInt() and BYTE_MASK }
            }
            var rcon = 1
            for (i in nk until w.size) {
                var t = w[i - 1]
                if (i % nk == 0) {
                    t = subWord(rotWord(t)) xor (rcon shl ((WORD_BYTES - 1) * BITS_PER_BYTE))
                    rcon = xtime(rcon)
                } else if (nk > ROUNDS_OVER_KEY_WORDS && i % nk == WORD_BYTES) {
                    t = subWord(t)
                }
                w[i] = w[i - nk] xor t
            }
            return w
        }

        fun subBytes(s: IntArray) {
            for (i in s.indices) s[i] = SBOX[s[i]]
        }

        private const val COL_2 = 2
        private const val COL_3 = 3

        /** Row r of the column-major state rotates left by r. */
        fun shiftRows(s: IntArray) {
            for (r in 1 until WORD_BYTES) {
                val c0 = s[r]
                val c1 = s[WORD_BYTES + r]
                val c2 = s[COL_2 * WORD_BYTES + r]
                val c3 = s[COL_3 * WORD_BYTES + r]
                s[((WORD_BYTES - r) % WORD_BYTES) * WORD_BYTES + r] = c0
                s[((1 + WORD_BYTES - r) % WORD_BYTES) * WORD_BYTES + r] = c1
                s[((COL_2 + WORD_BYTES - r) % WORD_BYTES) * WORD_BYTES + r] = c2
                s[((COL_3 + WORD_BYTES - r) % WORD_BYTES) * WORD_BYTES + r] = c3
            }
        }

        /** Each column times {03}x^3 + {01}x^2 + {01}x + {02}: a[r] xor (column sum) xor xtime(a[r] xor a[r+1]). */
        fun mixColumns(s: IntArray) {
            for (c in 0 until WORD_BYTES) {
                val o = c * WORD_BYTES
                val a0 = s[o]
                val a1 = s[o + 1]
                val a2 = s[o + COL_2]
                val a3 = s[o + COL_3]
                val all = a0 xor a1 xor a2 xor a3
                s[o] = a0 xor all xor xtime(a0 xor a1)
                s[o + 1] = a1 xor all xor xtime(a1 xor a2)
                s[o + COL_2] = a2 xor all xor xtime(a2 xor a3)
                s[o + COL_3] = a3 xor all xor xtime(a3 xor a0)
            }
        }
    }
}

/**
 * AES-CTR over [data] with the 16-byte initial [counter] block, the counter incremented as one big-endian number.
 * Encryption and decryption are the same operation.
 */
internal fun aesCtr(key: ByteArray, counter: ByteArray, data: ByteArray): ByteArray =
    aesCtr(Aes(key), counter, data)

/** AES-CTR reusing a pre-expanded [aes] schedule. */
internal fun aesCtr(aes: Aes, counter: ByteArray, data: ByteArray): ByteArray {
    require(counter.size == BLOCK) { "counter block must be 16 bytes" }
    val ctr = counter.copyOf()
    val stream = ByteArray(BLOCK)
    val out = ByteArray(data.size)
    var i = 0
    while (i < data.size) {
        aes.encryptBlock(ctr, stream)
        val n = minOf(BLOCK, data.size - i)
        for (j in 0 until n) out[i + j] = (data[i + j].toInt() xor stream[j].toInt()).toByte()
        i += n
        increment(ctr)
    }
    return out
}

private fun increment(block: ByteArray) {
    for (k in block.lastIndex downTo 0) {
        block[k] = (block[k] + 1).toByte()
        if (block[k] != 0.toByte()) return
    }
}

/**
 * A channel's encryption key as the firmware expands its PSK (`Channels::getKey`): empty means no encryption, one
 * byte `n` (1..255) is the default key with its last byte raised by `n - 1` (0 means none), and other short keys are
 * zero-padded to AES-128 or AES-256.
 */
object ChannelKeys {
    /** The default PSK, `AQ==`, expanded: the key of a channel left on the default. */
    val DEFAULT: ByteArray = intArrayOf(
        0xd4, 0xf1, 0xbb, 0x3a, 0x20, 0x29, 0x07, 0x59, 0xf0, 0xbc, 0xff, 0xab, 0xcf, 0x4e, 0x69, 0x01,
    ).map { it.toByte() }.toByteArray()

    private val PSK_BASE64 = Base64.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)

    /** The key [psk] stands for; null when it means no encryption or is longer than 32 bytes. */
    fun expand(psk: ByteArray): ByteArray? = when {
        psk.isEmpty() -> null
        psk.size == 1 -> defaultVariant(psk[0].toInt() and BYTE_MASK)
        psk.size <= AES128_KEY -> psk.copyOf(AES128_KEY)
        psk.size <= AES256_KEY -> psk.copyOf(AES256_KEY)
        else -> null
    }

    /** PSK index [index]: 0 is no encryption, 1 the default key, and n the default key's last byte plus n - 1. */
    private fun defaultVariant(index: Int): ByteArray? =
        if (index == 0) null else DEFAULT.copyOf().also { it[it.lastIndex] = (it.last() + (index - 1)).toByte() }

    /** A base64 PSK as typed into a channel's settings, expanded; null for blank, unreadable or too long a key. */
    fun parse(base64: String): ByteArray? {
        val bytes = try {
            PSK_BASE64.decode(base64.trim())
        } catch (_: IllegalArgumentException) {
            null
        }
        return bytes?.takeIf { it.isNotEmpty() }?.let(::expand)
    }

    /** Whether [base64] reads as a usable PSK: blank (none given) or a key [parse] accepts. */
    fun isValid(base64: String): Boolean = base64.isBlank() || parse(base64) != null

    /**
     * The channel hash a packet's `channel` field carries over the air (`Channels::generateHash`): the XOR of the
     * name's bytes, XORed with the XOR of the expanded key's bytes.
     */
    fun hash(channelName: String, key: ByteArray): Int = xorBytes(channelName.encodeToByteArray()) xor xorBytes(key)

    private fun xorBytes(bytes: ByteArray): Int = bytes.fold(0) { acc, b -> acc xor (b.toInt() and BYTE_MASK) }
}

/**
 * The AES-CTR counter block the firmware starts from (`CryptoEngine::initNonce`): the packet id as a little-endian
 * 64-bit number, then the sender's node number little-endian, then four zero bytes.
 */
internal fun packetNonce(packetId: Long, fromNode: Long): ByteArray {
    val n = ByteArray(BLOCK)
    for (i in 0 until WORD_BYTES) {
        n[i] = (packetId ushr (i * BITS_PER_BYTE)).toByte()
        n[SENDER_OFFSET + i] = (fromNode ushr (i * BITS_PER_BYTE)).toByte()
    }
    return n
}

/** Where the sender's node number starts in the nonce: after the 64-bit packet id. */
private const val SENDER_OFFSET = 8
