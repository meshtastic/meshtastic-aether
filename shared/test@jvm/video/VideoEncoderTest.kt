package org.meshtastic.aether.video

import org.meshtastic.aether.audio.ChannelLayout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class VideoEncoderTest {
    private fun after(args: List<String>, flag: String) = args[args.indexOf(flag) + 1]

    @Test
    fun `served video goes to stdout as mpeg-ts with the audio from the loopback socket`() {
        val args = ffmpegArgs(VideoFormat(960, 540, 30), PcmInput(41_234, 48_000, ChannelLayout.Stereo))
        assertEquals("960x540", after(args, "-s"))
        assertTrue("tcp://127.0.0.1:41234" in args)
        assertEquals("2", after(args, "-ac"))
        assertEquals("60", after(args, "-g"), "a keyframe every two seconds")
        assertEquals("zerolatency", after(args, "-tune"))
        assertEquals(listOf("-f", "mpegts", "pipe:1"), args.takeLast(3))
    }

    @Test
    fun `a push url alone or beside the stream picks its container`() {
        val format = VideoFormat.DEFAULT
        val stereo = PcmInput(1, 48_000, ChannelLayout.Stereo)
        val pushed = ffmpegArgs(format, stereo, serve = false, pushTo = "rtmp://h/live/k")
        assertEquals(listOf("-f", "flv", "rtmp://h/live/k"), pushed.takeLast(3))
        val both = ffmpegArgs(format, PcmInput(1, 48_000, ChannelLayout.Surround51), pushTo = "rtsp://h:8554/a")
        assertEquals("[f=mpegts]pipe:1|[f=rtsp:onfail=ignore]rtsp://h:8554/a", both.last())
        assertEquals("6", after(both, "-ac"))
        assertEquals("mpegts", pushFormat("srt://h:9000"))
        assertFailsWith<IllegalArgumentException> { ffmpegArgs(format, stereo, serve = false) }
    }

    @Test
    fun `the bitrate cap scales with pixels per second`() {
        assertEquals(2_500, VideoFormat(960, 540, 30).maxKbps)
        assertEquals(10_000, VideoFormat(1920, 1080, 30).maxKbps)
        assertEquals(625, VideoFormat(320, 180, 15).maxKbps, "never under a quarter of the base")
    }

    // Slot k is the scene at the k-th slot's audio, so a late picture repeats the one before instead of drifting.
    @Test
    fun `picture slots follow the audio clock exactly`() {
        assertEquals(0L, slotAt(0, 30, 48_000))
        assertEquals(0L, slotAt(1_599, 30, 48_000))
        assertEquals(1L, slotAt(1_600, 30, 48_000))
        assertEquals(1_600L, slotStart(1, 30, 48_000))
        assertEquals(2_000L, slotStart(1, 24, 48_000))
        // A rate that does not divide 48 kHz still starts each slot on the first frame inside it.
        for (k in 0L..100L) assertEquals(k, slotAt(slotStart(k, 7, 48_000), 7, 48_000))
        assertEquals(7L * 3600 * 24 * 30, slotAt(7L * 3600 * 24 * 48_000, 30, 48_000), "a week does not overflow")
    }

    @Test
    fun `a push url with tee syntax in it is escaped`() {
        assertEquals("srt://h:9000?streamid=a\\|b\\[c\\]\\'\\\\", teeEscaped("srt://h:9000?streamid=a|b[c]'\\"))
        val args = ffmpegArgs(VideoFormat.DEFAULT, PcmInput(1, 48_000, ChannelLayout.Stereo), true, "udp://h:1?x=|")
        assertTrue(after(args, "tee").endsWith("udp://h:1?x=\\|"))
    }
}
