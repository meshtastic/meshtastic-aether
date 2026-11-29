package org.meshtastic.aether.ui

import org.meshtastic.aether.log.Level
import org.meshtastic.aether.theme.Brightness
import org.meshtastic.aether.theme.PaletteChoice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LaunchArgsTest {
    // Regression: the Projector look had no way in except the overlay, so a projector launch started dark.
    @Test
    fun `look names read in any case and the oled forms agree`() {
        assertEquals(PaletteChoice.Projector, parseLook("projector"))
        assertEquals(PaletteChoice.Projector, parseLook("Projector"))
        assertEquals(PaletteChoice.Standard, parseLook("STANDARD"))
        assertEquals(PaletteChoice.OledNight, parseLook("oled"))
        assertEquals(PaletteChoice.OledNight, parseLook("oled-night"))
        assertNull(parseLook("neon"))
        assertNull(parseLook(""))
    }

    @Test
    fun `a look flag rides along with a link and fullscreen`() {
        val a = parseLaunchArgs(arrayOf("--demo", "--look", "projector", "--fullscreen"))
        assertEquals(LinkChoice.Demo, a.link)
        assertEquals(PaletteChoice.Projector, a.look)
        assertTrue(a.fullscreen)
        assertNull(a.error)
        val b = parseLaunchArgs(arrayOf("--tcp", "node.local:4404", "--look", "oled"))
        assertEquals(LinkChoice.Tcp("node.local", 4404), b.link)
        assertEquals(PaletteChoice.OledNight, b.look)
    }

    // The MIDI output rides along with any link; an empty value is no output, not an output named "".
    @Test
    fun `a midi flag names the output and an empty one names none`() {
        val a = parseLaunchArgs(arrayOf("--demo", "--midi", "Surge XT"))
        assertEquals("Surge XT", a.midi)
        assertEquals(LinkChoice.Demo, a.link)
        assertNull(parseLaunchArgs(arrayOf("--demo", "--midi")).midi)
        assertNull(parseLaunchArgs(arrayOf("--demo")).midi)
    }

    @Test
    fun `an unreadable look or tcp value is an error and not a choice`() {
        val bad = parseLaunchArgs(arrayOf("--look", "neon"))
        assertNotNull(bad.error)
        assertTrue("projector" in bad.error)
        assertNull(bad.look)
        assertNull(parseLaunchArgs(arrayOf("--look")).look)
        assertNotNull(parseLaunchArgs(arrayOf("--look")).error)
        val tcp = parseLaunchArgs(arrayOf("--tcp", "host:70000"))
        assertNotNull(tcp.error)
        assertNull(tcp.link)
    }

    @Test
    fun `no arguments means no link no error and no look`() {
        val a = parseLaunchArgs(emptyArray())
        assertNull(a.link)
        assertNull(a.error)
        assertNull(a.look)
        assertEquals(false, a.fullscreen)
        assertEquals(LinkChoice.Replay, parseLaunchArgs(arrayOf("--replay")).link)
    }

    // A fullscreen launch with nothing saved defaults to Projector; a flag or a saved brightness wins.
    @Test
    fun `fullscreen defaults to projector only when no flag and nothing is saved`() {
        val projector = Brightness.preset(PaletteChoice.Projector)
        val standard = Brightness.preset(PaletteChoice.Standard)
        val oled = Brightness.preset(PaletteChoice.OledNight)
        assertEquals(projector, resolveBrightness(null, null, fullscreenLaunch = true))
        assertEquals(standard, resolveBrightness(null, null, fullscreenLaunch = false))
        assertEquals(0.4f, resolveBrightness(null, 0.4f, fullscreenLaunch = true))
        assertEquals(oled, resolveBrightness(PaletteChoice.OledNight, 0.4f, fullscreenLaunch = true))
        assertEquals(projector, resolveBrightness(PaletteChoice.Projector, null, fullscreenLaunch = false))
    }

    // Regression: a saved link reconnected on launch with no way to pick another radio.
    @Test
    fun `ask is read with or without other flags and defaults off`() {
        assertTrue(parseLaunchArgs(arrayOf("--ask")).ask)
        assertTrue(parseLaunchArgs(arrayOf("--fullscreen", "--ask", "--look", "oled")).ask)
        assertEquals(false, parseLaunchArgs(arrayOf("--demo")).ask)
        assertTrue(parseLaunchArgs(arrayOf("--ask", "--tcp", "host:70000")).ask)
        assertTrue(parseLaunchArgs(arrayOf("--ask", "--tcp", "node.local")).ask)
        assertTrue(parseLaunchArgs(arrayOf("--ask", "--look", "neon")).ask)
    }

    @Test
    fun `the reconnect link is dropped by ask a launch link an error or a tap first platform`() {
        val saved = LinkChoice.Tcp("node.local", 4403)
        assertEquals(saved, autoConnectLink(saved, ask = false, autoConnects = true, hasLaunchLink = false, hasLaunchError = false))
        assertNull(autoConnectLink(saved, ask = true, autoConnects = true, hasLaunchLink = false, hasLaunchError = false))
        assertNull(autoConnectLink(saved, ask = false, autoConnects = false, hasLaunchLink = false, hasLaunchError = false))
        assertNull(autoConnectLink(saved, ask = false, autoConnects = true, hasLaunchLink = true, hasLaunchError = false))
        assertNull(autoConnectLink(saved, ask = false, autoConnects = true, hasLaunchLink = false, hasLaunchError = true))
        assertNull(autoConnectLink(null, ask = false, autoConnects = true, hasLaunchLink = false, hasLaunchError = false))
    }

    @Test
    fun `serial opens a port at launch and a missing port is an error`() {
        assertEquals(LinkChoice.Serial("/dev/ttyACM0", "/dev/ttyACM0"), parseLaunchArgs(arrayOf("--serial", "/dev/ttyACM0")).link)
        val missing = parseLaunchArgs(arrayOf("--serial"))
        assertNull(missing.link)
        assertNotNull(missing.error)
        assertNotNull(parseLaunchArgs(arrayOf("--serial", "--fullscreen")).error)
    }

    // Regression: a typo in --log-level silently ran at the default level, hiding the lines the person asked for.
    @Test
    fun `a log level flag reads its level and a bad one is an error`() {
        assertEquals(Level.Debug, launchLogLevel(arrayOf("--demo", "--log-level", "debug")))
        assertEquals(null, launchLogLevel(arrayOf("--demo")))
        assertEquals(null, parseLaunchArgs(arrayOf("--log-level", "warn")).error)
        val bad = parseLaunchArgs(arrayOf("--log-level", "loud", "--demo"))
        assertEquals("Cannot use --log-level \"loud\": expected debug, info, warn or error.", bad.error)
        assertEquals(null, bad.link)
    }

    // Regression: a device run on MQTT needed its own build, since no launch flag named a broker.
    @Test
    fun `a bare mqtt flag listens to the public broker with its shared login`() {
        val a = parseLaunchArgs(arrayOf("--mqtt", "--fullscreen"))
        assertEquals(LinkChoice.Mqtt("mqtt.meshtastic.org", "msh/US", "meshdev", "large4cats"), a.link)
        assertNull(a.error)
        assertTrue(a.fullscreen)
        assertEquals(a.link, parseLaunchArgs(arrayOf("--mqtt")).link)
    }

    @Test
    fun `an mqtt flag takes a broker and a root topic and another broker gets no login`() {
        val a = parseLaunchArgs(arrayOf("--mqtt", "tls://broker.example:8883", "--mqtt-topic", "msh/EU_868/"))
        assertEquals(LinkChoice.Mqtt("tls://broker.example:8883", "msh/EU_868"), a.link)
        assertNull(a.error)
    }

    @Test
    fun `a bad mqtt broker or root topic is an error and not a choice`() {
        val broker = parseLaunchArgs(arrayOf("--mqtt", "http://x"))
        assertNull(broker.link)
        assertNotNull(broker.error)
        assertTrue("--mqtt" in broker.error)
        val root = parseLaunchArgs(arrayOf("--mqtt", "--mqtt-topic", "msh/+/2"))
        assertNull(root.link)
        assertNotNull(root.error)
        assertTrue("--mqtt-topic" in root.error)
        assertNotNull(parseLaunchArgs(arrayOf("--mqtt", "--mqtt-topic")).error)
    }

    // The order the other connection flags already keep: a node named outright wins over a broker, a broker over the demo.
    @Test
    fun `serial and tcp win over mqtt and mqtt wins over the demo`() {
        assertEquals(LinkChoice.Tcp("node.local", 4403), parseLaunchArgs(arrayOf("--mqtt", "--tcp", "node.local")).link)
        assertEquals(LinkChoice.Serial("COM3", "COM3"), parseLaunchArgs(arrayOf("--mqtt", "--serial", "COM3")).link)
        assertTrue(parseLaunchArgs(arrayOf("--demo", "--mqtt")).link is LinkChoice.Mqtt)
        assertTrue(parseLaunchArgs(arrayOf("--mqtt", "--ask")).ask)
    }

    @Test
    fun `parseTcp accepts bracketed and bare IPv6 addresses`() {
        assertEquals(LinkChoice.Tcp("fe80::1", 4403), LinkChoice.parseTcp("[fe80::1]"))
        assertEquals(LinkChoice.Tcp("fe80::1", 4404), LinkChoice.parseTcp("[fe80::1]:4404"))
        assertEquals(LinkChoice.Tcp("fe80::1", 4403), LinkChoice.parseTcp("fe80::1"))
        assertNull(LinkChoice.parseTcp("[fe80::1]:99999"))
        assertNull(LinkChoice.parseTcp("[]"))
    }

    @Test
    fun `genre flag selects a registered genre and rejects an unknown one`() {
        val ambient = parseLaunchArgs(arrayOf("--demo", "--genre", "AMBIENT"))
        assertNull(ambient.error)
        assertEquals("ambient", ambient.genre?.id)
        assertEquals(LinkChoice.Demo, ambient.link)

        val none = parseLaunchArgs(arrayOf("--demo"))
        assertNull(none.genre)

        val bad = parseLaunchArgs(arrayOf("--demo", "--genre", "polka"))
        assertNotNull(bad.error)
        assertNull(bad.link)
    }

    @Test
    fun `channels flag asks for a speaker layout and rejects an unknown one`() {
        val surround = parseLaunchArgs(arrayOf("--demo", "--channels", "5.1"))
        assertNull(surround.error)
        assertEquals(org.meshtastic.aether.audio.ChannelLayout.Surround51, surround.channels)
        assertEquals(LinkChoice.Demo, surround.link)

        assertNull(parseLaunchArgs(arrayOf("--demo")).channels)

        val bad = parseLaunchArgs(arrayOf("--demo", "--channels", "4.0"))
        assertNotNull(bad.error)
        assertNull(bad.link)
    }
}
