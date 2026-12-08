package org.meshtastic.aether.light

actual fun lightsSupported(): Boolean = false

actual fun openLightOutput(target: LightTarget): LightOutput? = null
