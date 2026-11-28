package org.meshtastic.aether

import org.meshtastic.aether.update.Channel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PlatformJvmTest {
    @Test
    fun `platform name is reported`() {
        assertTrue(getPlatform().name.isNotBlank())
    }

    // Regression: a desktop snapshot beside a release would overwrite the release's saved node and volume.
    @Test
    fun `a snapshot keeps its settings apart and a release keeps the original node`() {
        assertEquals("org/meshtastic/aether", preferencesNode(Channel.RELEASE))
        assertEquals("org/meshtastic/aether", preferencesNode(Channel.DEV))
        assertNotEquals(preferencesNode(Channel.RELEASE), preferencesNode(Channel.SNAPSHOT))
    }
}
