package org.meshtastic.aether.ui

import org.meshtastic.aether.log.Level
import org.meshtastic.aether.theme.Brightness
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LaunchArgsTest {
    // Regression: a projector launch had no way to start bright except the overlay.
    @Test
    fun `brightness reads a level from 0 to 100 and nothing else`() {
        assertEquals(0.4f, parseBrightness("40"))
        assertEquals(0f, parseBrightness("0"))
        assertEquals(1f, parseBrightness("100"))
        assertEquals(0.55f, parseBrightness(" 55% "))
        assertNull(parseBrightness("projector"))
        assertNull(parseBrightness("101"))
        assertNull(parseBrightness("-5"))
        assertNull(parseBrightness("neon"))
        assertNull(parseBrightness(""))
    }

    @Test
    fun `a brightness flag rides along with a link and fullscreen`() {
        val a = parseLaunchArgs(arrayOf("--demo", "--brightness", "80", "--fullscreen"))
        assertEquals(LinkChoice.Demo, a.link)
        assertEquals(0.8f, a.brightness)
        assertTrue(a.fullscreen)
        assertNull(a.error)
        val b = parseLaunchArgs(arrayOf("--tcp", "node.local:4404", "--brightness", "25"))
        assertEquals(LinkChoice.Tcp("node.local", 4404), b.link)
        assertEquals(0.25f, b.brightness)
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
    fun `an unreadable brightness or tcp value is an error and not a choice`() {
        val bad = parseLaunchArgs(arrayOf("--brightness", "neon"))
        assertNotNull(bad.error)
        assertTrue("0 to 100" in bad.error)
        assertNull(bad.brightness)
        assertNull(parseLaunchArgs(arrayOf("--brightness")).brightness)
        assertNotNull(parseLaunchArgs(arrayOf("--brightness")).error)
        val tcp = parseLaunchArgs(arrayOf("--tcp", "host:70000"))
        assertNotNull(tcp.error)
        assertNull(tcp.link)
    }

    @Test
    fun `no arguments means no link no error and no brightness`() {
        val a = parseLaunchArgs(emptyArray())
        assertNull(a.link)
        assertNull(a.error)
        assertNull(a.brightness)
        assertEquals(false, a.fullscreen)
        assertEquals(LinkChoice.Replay, parseLaunchArgs(arrayOf("--replay")).link)
    }

    // A fullscreen launch with nothing saved starts at the top; a flag or a saved brightness wins.
    @Test
    fun `fullscreen starts at the top only when no flag and nothing is saved`() {
        assertEquals(Brightness.FULLSCREEN, resolveBrightness(null, null, fullscreenLaunch = true))
        assertEquals(Brightness.DEFAULT, resolveBrightness(null, null, fullscreenLaunch = false))
        assertEquals(0.4f, resolveBrightness(null, 0.4f, fullscreenLaunch = true))
        assertEquals(0.3f, resolveBrightness(0.3f, 0.4f, fullscreenLaunch = true))
        assertEquals(1f, resolveBrightness(1f, null, fullscreenLaunch = false))
    }

    // Regression: a saved link reconnected on launch with no way to pick another radio.
    @Test
    fun `ask is read with or without other flags and defaults off`() {
        assertTrue(parseLaunchArgs(arrayOf("--ask")).ask)
        assertTrue(parseLaunchArgs(arrayOf("--fullscreen", "--ask", "--brightness", "20")).ask)
        assertEquals(false, parseLaunchArgs(arrayOf("--demo")).ask)
        assertTrue(parseLaunchArgs(arrayOf("--ask", "--tcp", "host:70000")).ask)
        assertTrue(parseLaunchArgs(arrayOf("--ask", "--tcp", "node.local")).ask)
        assertTrue(parseLaunchArgs(arrayOf("--ask", "--brightness", "neon")).ask)
    }

    @Test
    fun `the reconnect link is dropped by ask a launch link an error or a tap first platform`() {
        val saved = LinkChoice.Tcp("node.local", 4403)
        assertEquals(
            saved,
            autoConnectLink(saved, ask = false, autoConnects = true, hasLaunchLink = false, hasLaunchError = false),
        )
        assertNull(
            autoConnectLink(saved, ask = true, autoConnects = true, hasLaunchLink = false, hasLaunchError = false),
        )
        assertNull(
            autoConnectLink(saved, ask = false, autoConnects = false, hasLaunchLink = false, hasLaunchError = false),
        )
        assertNull(
            autoConnectLink(saved, ask = false, autoConnects = true, hasLaunchLink = true, hasLaunchError = false),
        )
        assertNull(
            autoConnectLink(saved, ask = false, autoConnects = true, hasLaunchLink = false, hasLaunchError = true),
        )
        assertNull(
            autoConnectLink(null, ask = false, autoConnects = true, hasLaunchLink = false, hasLaunchError = false),
        )
    }

    @Test
    fun `a saved demo never starts at launch`() {
        val demo = LinkChoice.Demo
        assertNull(
            autoConnectLink(demo, ask = false, autoConnects = true, hasLaunchLink = false, hasLaunchError = false),
        )
    }

    @Test
    fun `serial opens a port at launch and a missing port is an error`() {
        assertEquals(
            LinkChoice.Serial("/dev/ttyACM0", "/dev/ttyACM0"),
            parseLaunchArgs(arrayOf("--serial", "/dev/ttyACM0")).link,
        )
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

    // The order the other connection flags already keep: a node named outright wins over a broker,
    // a broker over the demo.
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
    fun `visual flag selects a registered visual and rejects an unknown one`() {
        val ambient = parseLaunchArgs(arrayOf("--demo", "--visual", "Ambient"))
        assertNull(ambient.error)
        assertEquals("ambient", ambient.visual?.id)
        assertEquals(LinkChoice.Demo, ambient.link)

        assertNull(parseLaunchArgs(arrayOf("--demo")).visual)

        val bad = parseLaunchArgs(arrayOf("--demo", "--visual", "lava"))
        assertTrue(bad.error.orEmpty().contains("--visual"))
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

    // An install launched with --kiosk must lock even beside a link, and a plain launch must stay unlocked.
    @Test
    fun `kiosk flag rides along with a link and is off without it`() {
        val a = parseLaunchArgs(arrayOf("--tcp", "node.local", "--kiosk", "--fullscreen"))
        assertTrue(a.kiosk)
        assertEquals(LinkChoice.Tcp("node.local", 4403), a.link)
        assertTrue(a.fullscreen)
        assertNull(a.error)
        assertFalse(parseLaunchArgs(arrayOf("--demo")).kiosk)
    }

    @Test
    fun `tune flags pin parameters for the launch and a bad one is an error`() {
        val tuned = parseLaunchArgs(arrayOf("--demo", "--tune", "tilt=8,wobble=2", "--tune", "phrase-speed=0.75"))
        assertNull(tuned.error)
        assertEquals(LinkChoice.Demo, tuned.link)
        assertEquals(8.0, tuned.tune[org.meshtastic.aether.mood.ParamKey.Tilt])
        assertEquals(2.0, tuned.tune[org.meshtastic.aether.mood.ParamKey.Wobble])
        assertEquals(0.75, tuned.tune[org.meshtastic.aether.mood.ParamKey.PhraseSpeed])

        assertTrue(parseLaunchArgs(arrayOf("--demo")).tune.isEmpty)

        val bad = parseLaunchArgs(arrayOf("--demo", "--tune", "signal-gain=2"))
        assertTrue(bad.error.orEmpty().contains("--tune"))
        assertTrue(bad.error.orEmpty().contains("turn-time"), "the error lists the keys")
        assertNull(bad.link)
    }
}
