package org.meshtastic.aether.audio

import java.net.HttpURLConnection
import java.net.URI
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class AudioStreamTest {
    private fun ByteArray.int(at: Int, bytes: Int): Long =
        (0 until bytes).fold(0L) { acc, i -> acc or ((this[at + i].toLong() and 0xFF) shl (8 * i)) }

    private fun ByteArray.text(at: Int) = String(copyOfRange(at, at + 4), Charsets.US_ASCII)

    // The canonical 44-byte PCM WAV layout, with the RIFF and data sizes at their no-end value
    // so a player keeps reading.
    @Test
    fun `the stream header is a 16-bit stereo pcm wav with no length`() {
        val h = wavStreamHeader(48_000)
        assertEquals(44, h.size)
        assertEquals("RIFF", h.text(0))
        assertEquals(0xFFFFFFFFL, h.int(4, 4))
        assertEquals("WAVE", h.text(8))
        assertEquals("fmt ", h.text(12))
        assertEquals(16L, h.int(16, 4))
        assertEquals(1L, h.int(20, 2), "PCM")
        assertEquals(2L, h.int(22, 2), "stereo")
        assertEquals(48_000L, h.int(24, 4))
        assertEquals(192_000L, h.int(28, 4), "byte rate")
        assertEquals(4L, h.int(32, 2), "block align")
        assertEquals(16L, h.int(34, 2), "bits")
        assertEquals("data", h.text(36))
        assertEquals(0xFFFFFFFFL, h.int(40, 4))
    }

    // A listener must hear the blocks the sink renders, as little-endian 16-bit samples after the header.
    @Test
    fun `a listener gets the header then the rendered samples`() {
        AudioStreamServer(0, 48_000).use { server ->
            val block = FloatArray(PUMP_BLOCK_FRAMES * 2) { if (it % 2 == 0) 0.5f else -1f }
            val conn = URI("http://127.0.0.1:${server.port}/").toURL().openConnection() as HttpURLConnection
            val feeder = thread {
                while (!Thread.currentThread().isInterrupted) {
                    server.offer(block, PUMP_BLOCK_FRAMES)
                    try {
                        Thread.sleep(10)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }
            try {
                assertEquals(200, conn.responseCode)
                assertEquals("audio/wav", conn.contentType)
                val got = conn.inputStream.readNBytes(44 + 8)
                assertContentEquals(wavStreamHeader(48_000), got.copyOfRange(0, 44))
                assertEquals(16_384L, got.int(44, 2), "0.5 as 16-bit")
                assertEquals(-32_767, got.int(46, 2).toInt().toShort().toInt(), "-1 as 16-bit")
            } finally {
                feeder.interrupt()
                feeder.join()
                conn.disconnect()
            }
        }
    }

    // Regression: a surround stream under a plain stereo header plays as noise or with guessed speakers.
    @Test
    fun `a five point one stream header is extensible with no length`() {
        val h = wavStreamHeader(48_000, ChannelLayout.Surround51)
        assertEquals(68, h.size)
        assertEquals(0xFFFFFFFFL, h.int(4, 4))
        assertEquals(0xFFFEL, h.int(20, 2), "WAVE_FORMAT_EXTENSIBLE")
        assertEquals(6L, h.int(22, 2), "channels")
        assertEquals(12L, h.int(32, 2), "block align")
        assertEquals(0x60FL, h.int(40, 4), "channel mask")
        assertEquals("data", h.text(60))
        assertEquals(0xFFFFFFFFL, h.int(64, 4))
    }

    @Test
    fun `a surround listener gets every channel of each frame in order`() {
        val layout = ChannelLayout.Surround71
        AudioStreamServer(0, 48_000, layout).use { server ->
            val block = FloatArray(PUMP_BLOCK_FRAMES * 8) { (it % 8) / 8f }
            val conn = URI("http://127.0.0.1:${server.port}/").toURL().openConnection() as HttpURLConnection
            val feeder = thread {
                while (!Thread.currentThread().isInterrupted) {
                    server.offer(block, PUMP_BLOCK_FRAMES)
                    try {
                        Thread.sleep(10)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }
            try {
                assertEquals(200, conn.responseCode)
                val got = conn.inputStream.readNBytes(68 + 32)
                assertContentEquals(wavStreamHeader(48_000, layout), got.copyOfRange(0, 68))
                for (c in 0 until 8) {
                    val expected = Math.round(c / 8.0 * 32_767)
                    assertEquals(expected, got.int(68 + 2 * c, 2), "channel $c")
                }
            } finally {
                feeder.interrupt()
                feeder.join()
                conn.disconnect()
            }
        }
    }
}
