package org.meshtastic.aether

import platform.UIKit.UIDevice

internal class IOSPlatform : Platform {
    override val name: String = UIDevice.currentDevice.systemName() + " " + UIDevice.currentDevice.systemVersion
    override val supportsTcp: Boolean = true
    override val lookaheadMillis: Int = 400
    override val needsTapToStart: Boolean = false
    override val hasKeyboard: Boolean = false
    override val hasSystemBack: Boolean = false
    override val autoConnects: Boolean = true

    override fun resumeAudio() = Unit
}
