package org.meshtastic.aether.ui

import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.ble.BleRadio
import org.meshtastic.aether.midi.MidiChoice
import org.meshtastic.aether.theme.Brightness
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SettingsTest {
    // Regression: the saved link is what a relaunch reconnects to; a lossy encoding would reconnect to the wrong node.
    @Test
    fun `a saved tcp link reads back with the same host and port`() {
        val store = MemoryStore()
        Settings(store).link = LinkChoice.Tcp("mesh-node.local", 4410)
        assertEquals(LinkChoice.Tcp("mesh-node.local", 4410), Settings(store).link)
    }

    @Test
    fun `the demo and a websocket address survive a round trip`() {
        val store = MemoryStore()
        Settings(store).link = LinkChoice.Demo
        assertEquals(LinkChoice.Demo, Settings(store).link)
        Settings(store).link = LinkChoice.WebSocket("ws://10.0.0.5:80/ws?a=b|c")
        assertEquals(LinkChoice.WebSocket("ws://10.0.0.5:80/ws?a=b|c"), Settings(store).link)
    }

    // Regression: a relaunch reconnects to the saved broker; losing the root topic or key would change what plays.
    @Test
    fun `an MQTT broker survives a round trip with a password holding the separator`() {
        val store = MemoryStore()
        val mqtt = LinkChoice.Mqtt("tls://broker.example:8883", "msh/EU_868", "me", "p|a|ss", "AQ==")
        Settings(store).link = mqtt
        assertEquals(mqtt, Settings(store).link)
        assertEquals(LinkChoice.Mqtt("mqtt.meshtastic.org"), decodeLink("mqtt|mqtt.meshtastic.org"))
        assertNull(decodeLink("mqtt||msh/US"))
    }

    // Regression: a username holding the separator skipped the save, so the next launch reopened the old broker.
    @Test
    fun `every MQTT field survives a round trip whatever it holds`() {
        val store = MemoryStore()
        val mqtt = LinkChoice.Mqtt("ws://h/p%7C|q", "msh/a|b%", "me|you", "AQ==", "pa|ss")
        Settings(store).link = mqtt
        assertEquals(mqtt, Settings(store).link)
    }

    @Test
    fun `the MQTT password stays out of the log line a link prints`() {
        assertFalse("large4cats" in LinkChoice.Mqtt("h", password = "large4cats").toString())
    }

    // A serial radio is saved, unlike a Bluetooth pick, so the app can reopen it on the next launch.
    @Test
    fun `a serial port survives a round trip and a missing label falls back to the path`() {
        val store = MemoryStore()
        Settings(store).link = LinkChoice.Serial("/dev/serial/by-id/usb-RAK_4631-if00", "RAK4631")
        assertEquals(LinkChoice.Serial("/dev/serial/by-id/usb-RAK_4631-if00", "RAK4631"), Settings(store).link)
        assertEquals(LinkChoice.Serial("COM3", "COM3"), decodeLink("serial|COM3"))
        assertNull(decodeLink("serial|"))
    }

    // Regression: picking Bluetooth or the replay erased the saved TCP link,
    // so the next launch had nothing to reconnect to.
    @Test
    fun `choosing a link that cannot be saved keeps the saved one`() {
        val settings = Settings(MemoryStore())
        settings.link = LinkChoice.Tcp("a.local", 4403)
        settings.link = LinkChoice.Ble(BleRadio("Radio", -50, "AA:BB", Any()))
        assertEquals(LinkChoice.Tcp("a.local", 4403), settings.link)
        settings.link = LinkChoice.Replay
        assertEquals(LinkChoice.Tcp("a.local", 4403), settings.link)
        settings.link = LinkChoice.WebSocket("ws://b.local/ws")
        assertEquals(LinkChoice.WebSocket("ws://b.local/ws"), settings.link)
    }

    // Regression: after Disconnect, picking the replay turned reconnecting back on for the TCP node left behind.
    @Test
    fun `remembering a choice that cannot be saved leaves reconnecting off`() {
        val settings = Settings(MemoryStore())
        settings.remember(LinkChoice.Tcp("a.local", 4403))
        assertTrue(settings.reconnects)
        settings.reconnects = false
        settings.remember(LinkChoice.Replay)
        assertFalse(settings.reconnects)
        assertEquals(LinkChoice.Tcp("a.local", 4403), settings.link)
        settings.remember(LinkChoice.Demo)
        assertTrue(settings.reconnects)
        assertEquals(LinkChoice.Demo, settings.link)
    }

    @Test
    fun `an unsaveable choice with nothing saved leaves no link`() {
        val settings = Settings(MemoryStore())
        settings.link = LinkChoice.Replay
        assertNull(settings.link)
    }

    @Test
    fun `the headphone placement reads back and defaults to speakers`() {
        val store = MemoryStore()
        assertFalse(Settings(store).headphones)
        Settings(store).headphones = true
        assertTrue(Settings(store).headphones)
        Settings(store).headphones = false
        assertFalse(Settings(store).headphones)
    }

    @Test
    fun `the speakers read back and default to stereo when nothing valid is saved`() {
        val store = MemoryStore()
        assertEquals(ChannelLayout.Stereo, Settings(store).speakers)
        Settings(store).speakers = ChannelLayout.Surround71
        assertEquals(ChannelLayout.Surround71, Settings(store).speakers)
        store.put("speakers", "9.2")
        assertEquals(ChannelLayout.Stereo, Settings(store).speakers)
    }

    // Regression: volume and mute were forgotten on every launch, so the app always started at full.
    @Test
    fun `volume and mute read back and default to full and unmuted`() {
        val store = MemoryStore()
        assertEquals(1f, Settings(store).volume)
        assertFalse(Settings(store).muted)
        Settings(store).volume = 0.35f
        Settings(store).muted = true
        assertEquals(0.35f, Settings(store).volume)
        assertTrue(Settings(store).muted)
        Settings(store).muted = false
        assertFalse(Settings(store).muted)
    }

    @Test
    fun `a corrupt or out of range saved volume reads as a valid level`() {
        val store = MemoryStore()
        for ((junk, expected) in listOf("loud" to 1f, "" to 1f, "NaN" to 1f, "Infinity" to 1f, "7" to 1f, "-2" to 0f)) {
            store.put("volume", junk)
            assertEquals(expected, Settings(store).volume, "junk '$junk'")
        }
    }

    // Regression: the bright default for a fullscreen launch must yield to a brightness the person saved or flagged.
    @Test
    fun `the saved brightness is null until one is set`() {
        val store = MemoryStore()
        assertNull(Settings(store).savedBrightness)
        Settings(store).brightness = 0.4f
        assertEquals(0.4f, Settings(store).savedBrightness)
    }

    // A named setting saved before the brightness slider must come back as the level that draws the same scene, once.
    @Test
    fun `a setting saved by a build before the slider becomes its level once`() {
        for ((name, level) in listOf(
            "OledNight" to Brightness.BLACK_UNTIL,
            "Standard" to Brightness.DEFAULT,
            "Projector" to 1f,
        )) {
            val store = MemoryStore().also { it.put("palette", name) }
            assertEquals(level, Settings(store).savedBrightness, name)
            assertNull(store.get("palette"), name)
            assertEquals(level.toString(), store.get("brightness"), name)
        }
        val both = MemoryStore().also {
            it.put("palette", "Projector")
            it.put("brightness", "0.4")
        }
        assertEquals(0.4f, Settings(both).savedBrightness)
        assertNull(both.get("palette"))
    }

    // The MIDI choices come back on the next launch; a hand-edited or older value must not open a bad output or set a
    // delay the scheduler cannot honor.
    @Test
    fun `the midi choices read back and an out of range value reads as the nearest valid one`() {
        val store = MemoryStore()
        assertEquals(MidiChoice(), Settings(store).midi)
        val choice = MidiChoice(output = "Surge XT", playAlongside = true, releaseSeconds = 8.0, latencyMillis = 40)
        Settings(store).midi = choice
        assertEquals(choice, Settings(store).midi)
        store.put("midi_latency", "900")
        store.put("midi_release", "3.7")
        store.put("midi_output", " ")
        val read = Settings(store).midi
        assertEquals(MidiChoice.MAX_LATENCY, read.latencyMillis)
        assertEquals(MidiChoice.DEFAULT_RELEASE, read.releaseSeconds)
        assertNull(read.output)
        Settings(store).midi = read.copy(output = null)
        assertNull(store.get("midi_output"))
    }

    @Test
    fun `a corrupt saved link reads as no link`() {
        for (junk in listOf("", "tcp", "tcp||", "tcp|host|notaport", "tcp||4403", "ws|", "ws", "quic|x|1")) {
            val store = MemoryStore().also { it.put("link", junk) }
            assertNull(Settings(store).link, "junk '$junk'")
        }
    }

    @Test
    fun `the brightness defaults and junk reads as the default`() {
        val store = MemoryStore()
        assertEquals(Brightness.DEFAULT, Settings(store).brightness)
        store.put("palette", "Neon")
        assertEquals(Brightness.DEFAULT, Settings(store).brightness)
        for (junk in listOf("loud", "NaN", "Infinity")) {
            store.put("brightness", junk)
            assertEquals(Brightness.DEFAULT, Settings(store).brightness, "junk '$junk'")
        }
        store.put("brightness", "3")
        assertEquals(1f, Settings(store).brightness)
    }

    // Port rules: the phone API default is 4403 and a TCP port is 1..65535.
    @Test
    fun `a tcp argument takes host and optional port and rejects the rest`() {
        assertEquals(LinkChoice.Tcp("node.local", 4403), LinkChoice.parseTcp("node.local"))
        assertEquals(LinkChoice.Tcp("10.0.0.7", 4404), LinkChoice.parseTcp(" 10.0.0.7:4404 "))
        assertEquals(LinkChoice.Tcp("h", 65535), LinkChoice.parseTcp("h:65535"))
        for (bad in listOf("", "  ", "host:", "host:abc", "host:0", "host:65536", ":4403", "host:-1")) {
            assertNull(LinkChoice.parseTcp(bad), "bad '$bad'")
        }
    }

    // A saved opacity outside the range, or unreadable, must not leave a pane the text can't be read on.
    @Test
    fun `pane opacity reads back within its range and defaults when unset`() {
        val store = MemoryStore()
        val settings = Settings(store)
        assertEquals(PANE_OPACITY_DEFAULT, settings.paneOpacity)
        settings.paneOpacity = 0.7f
        assertEquals(0.7f, Settings(store).paneOpacity)
        settings.paneOpacity = 0.1f
        assertEquals(PANE_OPACITY_MIN, settings.paneOpacity)
        store.put("pane_opacity", "NaN")
        assertEquals(PANE_OPACITY_DEFAULT, settings.paneOpacity)
    }
}
