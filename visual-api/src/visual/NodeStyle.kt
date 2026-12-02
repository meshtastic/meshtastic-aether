package org.meshtastic.aether.visual

/**
 * How one node's facts shape its mark, cached by [Orb.factsVersion] so steady frames allocate nothing. Every value
 * is neutral until the node reports a role, hardware model, voltage, battery percent or uptime.
 */
class NodeStyle {
    /** Core radius and opacity multipliers from the node's role. */
    var coreSize = 1.0
        private set
    var coreAlpha = 1.0
        private set

    /** Halo tint offset in whole degrees (-8..8) from the hardware model name. */
    var haloHueDegrees = 0
        private set

    /** Halo size multiplier from uptime and brightness multiplier from voltage or external power. */
    var haloScale = 1.0
        private set
    var brightness = 1.0
        private set

    /** Brightness multiplier of the low-battery flicker now, 1.0 when not flickering; see [BatteryFlicker]. */
    var flicker = 1.0
        private set

    private var flickerPhase = 0.0
    private var version = -1

    /** Updates the cached attribute multipliers whenever [o]'s facts changed. */
    fun refresh(o: Orb) {
        if (o.factsVersion == version) return
        version = o.factsVersion
        coreSize = EventLook.coreSize(o.role)
        coreAlpha = EventLook.coreAlpha(o.role)
        haloHueDegrees = EventLook.hardwareHueDegrees(o.hardware)
        brightness = EventLook.brightness(o.voltage, o.batteryPct)
        haloScale = EventLook.haloScale(o.uptimeSeconds)
    }

    /** Refreshes cached facts and advances the smooth low-battery flicker over [dtSeconds]. */
    fun step(o: Orb, dtSeconds: Double) {
        refresh(o)
        if (dtSeconds <= 0.0) return
        val hz = BatteryFlicker.flickerHz(o.batteryPct)
        if (hz > 0.0) {
            flickerPhase = BatteryFlicker.advanceFlicker(flickerPhase, hz, dtSeconds)
            flicker = BatteryFlicker.flickerFactor(o.batteryPct, flickerPhase)
        } else {
            flicker = 1.0
        }
    }
}
