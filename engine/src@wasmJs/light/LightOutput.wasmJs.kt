package org.meshtastic.aether.light

// A browser cannot send UDP, and the controller's HTTP API is plain http, which an https page may not reach.
actual fun lightsSupported(): Boolean = false

actual fun openLightOutput(target: LightTarget): LightOutput? = null
