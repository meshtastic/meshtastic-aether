package org.meshtastic.aether.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The desktop reads its OS's reduced motion setting: macOS's Reduce Motion and GNOME's animations switch. */
class DesktopMotionTest {
    @Test
    fun `macOS reads Reduce Motion and Linux reads the GNOME animations switch`() {
        assertEquals("reduceMotion", DesktopMotion.command("Mac OS X")?.last())
        assertEquals("enable-animations", DesktopMotion.command("Linux")?.last())
        assertNull(DesktopMotion.command("Windows 11"))
    }

    @Test
    fun `macOS reduces motion only when Reduce Motion prints 1`() {
        assertTrue(DesktopMotion.parse("Mac OS X", "1\n"))
        assertFalse(DesktopMotion.parse("Mac OS X", "0\n"))
        assertFalse(DesktopMotion.parse("Mac OS X", ""))
    }

    @Test
    fun `GNOME reduces motion only when animations are off`() {
        assertTrue(DesktopMotion.parse("Linux", "false\n"))
        assertFalse(DesktopMotion.parse("Linux", "true\n"))
        assertFalse(DesktopMotion.parse("Linux", "No such schema"))
    }
}
