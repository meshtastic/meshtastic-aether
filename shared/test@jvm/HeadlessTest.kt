package org.meshtastic.aether

import org.meshtastic.aether.ble.BleRadio
import org.meshtastic.aether.light.LightChoice
import org.meshtastic.aether.midi.MidiChoice
import org.meshtastic.aether.ui.LinkChoice
import org.meshtastic.aether.video.H264Encoder
import org.meshtastic.aether.video.VideoFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class HeadlessTest {
    private val outputs = listOf("Gervill", "VirMIDI [hw:1,0,0]", "Surge XT")

    private fun ready(vararg args: String, saved: LinkChoice? = null, midi: MidiChoice = MidiChoice()): HeadlessPlan =
        assertIs<HeadlessResolution.Ready>(headlessPlan(arrayOf("--headless", *args), saved, midi, outputs)).plan

    private fun refused(vararg args: String, saved: LinkChoice? = null, midi: MidiChoice = MidiChoice()): String =
        assertIs<HeadlessResolution.Refused>(headlessPlan(arrayOf("--headless", *args), saved, midi, outputs)).message

    @Test
    fun `a midi flag plays to that output only with no sound card`() {
        val plan = ready("--demo", "--midi", "virmidi")
        assertEquals(LinkChoice.Demo, plan.link)
        assertEquals("virmidi", plan.midi.output)
        assertTrue(plan.midiOnly)
    }

    // A headless install is configured by its flags: --wled must light that strip even with other lights saved.
    @Test
    fun `the wled flags light that strip in place of the saved lights`() {
        val saved = SavedLook(lights = LightChoice(target = "old.local", leds = 30))
        val flagged = headlessPlan(
            arrayOf("--headless", "--demo", "--wled", "wled.local:5000", "--wled-leds", "144"),
            null,
            MidiChoice(),
            outputs,
            saved,
        )
        assertEquals(LightChoice("wled.local:5000", 144), assertIs<HeadlessResolution.Ready>(flagged).plan.lights)
        val unflagged = headlessPlan(arrayOf("--headless", "--demo"), null, MidiChoice(), outputs, saved)
        assertEquals(saved.lights, assertIs<HeadlessResolution.Ready>(unflagged).plan.lights)
        assertTrue("--wled" in refused("--demo", "--wled", "--demo"))
    }

    // The saved release and latency are the person's tuning for their synth; a launch flag names only the output.
    @Test
    fun `the saved midi choices apply with the flag naming the output`() {
        val saved = MidiChoice(output = "Surge XT", releaseSeconds = 8.0, latencyMillis = 30)
        val plan = ready("--tcp", "node.local", "--midi", "VirMIDI", midi = saved)
        assertEquals(LinkChoice.Tcp("node.local", 4403), plan.link)
        assertEquals(MidiChoice(output = "VirMIDI", releaseSeconds = 8.0, latencyMillis = 30), plan.midi)
    }

    @Test
    fun `play alongside keeps the sound card and the built-in synth`() {
        val plan = ready("--demo", midi = MidiChoice(output = "Surge XT", playAlongside = true))
        assertFalse(plan.midiOnly)
    }

    @Test
    fun `no midi output plays to the speakers`() {
        val plan = ready("--replay")
        assertEquals(null, plan.midi.output)
        assertFalse(plan.midiOnly)
    }

    // A server listening to a broker had to save the connection from the window app first.
    @Test
    fun `an mqtt flag opens the broker headless`() {
        val plan = ready("--mqtt", "--stream", saved = LinkChoice.Tcp("10.0.0.5", 4403))
        assertEquals(LinkChoice.Mqtt("mqtt.meshtastic.org", "msh/US", "meshdev", "large4cats"), plan.link)
        assertTrue("--mqtt" in refused("--mqtt", "http://x"))
    }

    @Test
    fun `the saved connection opens when no flag names one`() {
        assertEquals(LinkChoice.Tcp("10.0.0.5", 4403), ready(saved = LinkChoice.Tcp("10.0.0.5", 4403)).link)
        assertEquals(LinkChoice.Demo, ready("--demo", saved = LinkChoice.Tcp("10.0.0.5", 4403)).link)
    }

    // A server has no screen to fall back to, so every way the window app would ask must instead say why it stops.
    @Test
    fun `a run with nothing to open or ask on is refused with the reason`() {
        assertTrue("--demo" in refused())
        assertTrue("--ask" in refused("--ask", "--demo"))
        assertTrue("--tcp" in refused("--tcp", "host:99999"))
        assertTrue("Bluetooth" in refused(saved = LinkChoice.Ble(BleRadio("Node", null, "AA:BB", Unit))))
    }

    // A missing output would otherwise run silently with no sound card; the refusal lists what is there.
    @Test
    fun `a midi output that is not there is refused with the outputs listed`() {
        val message = refused("--demo", "--midi", "Pianoteq")
        assertTrue("Pianoteq" in message)
        assertTrue("Surge XT" in message)
        val saved = refused("--demo", midi = MidiChoice(output = "Unplugged"))
        assertTrue("Unplugged" in saved)
    }

    // A stream carries the built-in synth, so MIDI alongside it must not switch the synth off.
    @Test
    fun `a stream plays the built-in synth even with a midi output`() {
        assertEquals(DEFAULT_STREAM_PORT, ready("--demo", "--stream").streamPort)
        assertEquals(DEFAULT_STREAM_PORT, ready("--stream", "--demo").streamPort)
        val plan = ready("--demo", "--stream", "9000", "--midi", "VirMIDI")
        assertEquals(9000, plan.streamPort)
        assertFalse(plan.midiOnly)
        assertTrue("--stream" in refused("--demo", "--stream", "70000"))
        assertTrue("--stream" in refused("--demo", "--stream", "radio"))
    }

    @Test
    fun `genre flag selects the genre for headless playback and refuses unknown ones`() {
        assertEquals("ambient", ready("--demo").genre.id)
        assertEquals("ambient", ready("--demo", "--genre", "Ambient").genre.id)
        assertTrue("--genre" in refused("--demo", "--genre", "polka"))
    }

    // Regression: a stream serving stereo when 7.1 was asked for gives a receiver nothing behind the listener.
    @Test
    fun `the channels flag reaches the plan and stereo is the default`() {
        assertEquals(
            org.meshtastic.aether.audio.ChannelLayout.Surround71,
            ready("--demo", "--stream", "--channels", "7.1").channels,
        )
        assertEquals(org.meshtastic.aether.audio.ChannelLayout.Stereo, ready("--demo", "--stream").channels)
    }

    // A video needs somewhere to go: the stream port serves it beside the WAV, and a push URL needs no port.
    @Test
    fun `a video plays at its size and goes to the stream port or a push url`() {
        val served = ready("--demo", "--stream", "--video", "1280x720@24")
        assertEquals(VideoFormat(1280, 720, 24), served.video?.format)
        assertFalse(served.midiOnly)
        assertEquals(VideoFormat.DEFAULT, ready("--demo", "--stream", "--video").video?.format)
        val pushed = ready("--demo", "--video-to", "rtsp://localhost:8554/aether", "--midi", "virmidi")
        assertEquals(VideoFormat.DEFAULT, pushed.video?.format)
        assertEquals("rtsp://localhost:8554/aether", pushed.video?.pushTo)
        assertEquals(null, pushed.streamPort)
        assertFalse(pushed.midiOnly, "the video carries the built-in synth")
        assertEquals(null, ready("--demo", "--stream").video)
    }

    @Test
    fun `a video encoder is taken from its flag and x264 is the default`() {
        assertEquals(H264Encoder.X264, ready("--demo", "--stream", "--video").video?.encoder)
        assertEquals(
            H264Encoder.NVENC,
            ready("--demo", "--stream", "--video", "1920x1080", "--video-encoder", "nvenc").video?.encoder,
        )
        assertEquals(
            H264Encoder.NVENC,
            ready("--demo", "--video-to", "rtsp://localhost:8554/aether", "--video-encoder", "nvenc").video?.encoder,
        )
    }

    @Test
    fun `an unknown video encoder or one without a video is refused`() {
        assertTrue("x264 or nvenc" in refused("--demo", "--stream", "--video", "--video-encoder", "qsv"))
        assertTrue("x264 or nvenc" in refused("--demo", "--stream", "--video", "--video-encoder"))
        assertTrue("--video" in refused("--demo", "--stream", "--video-encoder", "nvenc"))
    }

    @Test
    fun `a video with nowhere to go or a bad size or url is refused`() {
        assertTrue("--stream" in refused("--demo", "--video"))
        assertTrue("WxH" in refused("--demo", "--stream", "--video", "961x540"))
        assertTrue("WxH" in refused("--demo", "--stream", "--video", "big"))
        assertTrue("WxH" in refused("--demo", "--stream", "--video", "960x540@120"))
        assertTrue("URL" in refused("--demo", "--video-to", "localhost"))
        assertTrue("URL" in refused("--demo", "--video-to"))
    }

    @Test
    fun `video sizes take an optional frame rate and even sides only`() {
        assertEquals(VideoFormat(640, 360, 30), parseVideoFormat("640x360"))
        assertEquals(VideoFormat(1920, 1080, 60), parseVideoFormat("1920X1080@60"))
        assertEquals(null, parseVideoFormat("640x361"))
        assertEquals(null, parseVideoFormat("4000x2000"))
        assertEquals(null, parseVideoFormat("640x360@0"))
    }

    // The window's visual and brightness carry over, so the stream shows what the window would.
    @Test
    fun `the video draws the saved visual and brightness unless a flag names them`() {
        val args = arrayOf("--headless", "--demo", "--stream", "--video", "--brightness", "40")
        val plan = assertIs<HeadlessResolution.Ready>(
            headlessPlan(args, null, MidiChoice(), outputs, saved = SavedLook(brightness = 0.9f)),
        ).plan
        assertEquals(0.4f, plan.video!!.brightness, 0.001f)
        val saved = assertIs<HeadlessResolution.Ready>(
            headlessPlan(
                arrayOf("--headless", "--demo", "--stream", "--video"),
                null,
                MidiChoice(),
                outputs,
                saved = SavedLook(brightness = 0.9f),
            ),
        ).plan
        assertEquals(0.9f, saved.video!!.brightness)
    }

    @Test
    fun `a push url is logged without its key or password`() {
        assertEquals("rtmp://live.example:1935", redacted("rtmp://user:pw@live.example:1935/app/secret-key"))
        assertEquals("srt://10.0.0.2", redacted("srt://10.0.0.2?streamid=secret"))
        assertEquals("rtmp://(hidden)", redacted("rtmp://bad host/key"))
    }
}
