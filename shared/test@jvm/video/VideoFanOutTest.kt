package org.meshtastic.aether.video

import com.sun.net.httpserver.HttpServer
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VideoFanOutTest {
    // The PAT and PMT ffmpeg's MPEG-TS muxer writes for one H.264 and one AAC stream, padded to a packet.
    private val pat = packet("474000100000b00d0001c100000001f0002ab104")
    private val pmt = packet("475000100002b0170001c10000e100f0001be100f0000fe101f0002f44b99b")
    private val slice = packet("4701001000") // video PID 0x100, no adaptation field: not a keyframe
    private val key = packet("47410030074000000000") // video PID 0x100, random access flag set
    private val audioKey = packet("47410130074000000000") // audio PID 0x101 flags every frame; not a picture

    private fun packet(hex: String): ByteArray {
        val head = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        return head + ByteArray(188 - head.size) { 0xFF.toByte() }
    }

    private val fanOut = VideoFanOut()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext(VIDEO_PATH, fanOut::serve)
        start()
    }

    @AfterTest
    fun stop() {
        fanOut.close()
        server.stop(0)
    }

    @Test
    fun `only a video packet with the random access flag is a keyframe`() {
        assertTrue(isRandomAccess(key, 0))
        assertTrue(isRandomAccess(audioKey, 0), "the flag alone; the fan-out checks the PID")
        assertFalse(isRandomAccess(slice, 0))
        assertEquals(0x100, h264Pid(pmt, 0))
    }

    // A viewer that starts on slices it cannot decode sees errors until the next keyframe, up to two seconds.
    @Test
    fun `a viewer starts on the next video keyframe with the program tables ahead of it`() {
        val conn = URI(
            "http://127.0.0.1:${server.address.port}$VIDEO_PATH",
        ).toURL().openConnection() as HttpURLConnection
        conn.readTimeout = 5_000
        assertEquals(200, conn.responseCode)
        assertEquals("video/mp2t", conn.contentType)
        // Until the keyframe nothing reaches the viewer: tables and slices alone start no picture.
        val deadline = System.nanoTime() + 5_000_000_000L
        while (fanOut.viewerCount == 0 && System.nanoTime() < deadline) Thread.sleep(10)
        fanOut.offer(pat + pmt + slice + audioKey, 4 * 188)
        fanOut.offer(slice + key + slice, 3 * 188)
        val first = conn.inputStream.readNBytes(4 * 188)
        assertContentEquals(pat + pmt + key + slice, first)
        conn.disconnect()
    }
}
