package org.meshtastic.aether.ui

import org.meshtastic.aether.visual.SceneVisual
import org.meshtastic.aether.visual.VisualInstance

/** A visual that is only a name, for lists and settings; it cannot draw. */
internal class TestVisual(override val id: String) : SceneVisual {
    override val name = id.replaceFirstChar { it.uppercase() }
    override val description = "The $id test visual"

    override fun create(): VisualInstance = error("a test visual cannot draw")
}
