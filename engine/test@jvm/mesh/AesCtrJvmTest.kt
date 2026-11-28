package org.meshtastic.aether.mesh

import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals

class AesCtrJvmTest {
    // The JDK's AES/CTR is the reference: any slip in the pure-Kotlin rounds or counter shows on some key or length.
    @Test
    fun `the pure Kotlin AES-CTR matches the JDK for random keys and lengths`() {
        val rnd = Random(7)
        repeat(200) {
            val key = rnd.nextBytes(if (it % 2 == 0) 16 else 32)
            val iv = rnd.nextBytes(16)
            val data = rnd.nextBytes(rnd.nextInt(0, 300))
            val jdk = Cipher.getInstance("AES/CTR/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            }.doFinal(data)
            assertContentEquals(jdk, aesCtr(key, iv, data))
        }
    }
}
