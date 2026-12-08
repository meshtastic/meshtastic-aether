package org.meshtastic.aether

import org.meshtastic.aether.audio.resumeAudioFromGesture

internal class WasmPlatform : Platform {
    override val name: String = "Web with Kotlin/Wasm"
    override val supportsTcp: Boolean = false
    override val lookaheadMillis: Int = 1200
    override val needsTapToStart: Boolean = true
    override val isBrowser: Boolean = true
    override val hasKeyboard: Boolean = true
    override val hasSystemBack: Boolean = false
    override val autoConnects: Boolean = false

    override fun resumeAudio() = resumeAudioFromGesture()
}
