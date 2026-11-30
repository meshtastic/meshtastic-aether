package org.meshtastic.aether.visual

/**
 * The ambient look's own state, apart from the scene's facts: what each node's role, hardware and health make of its
 * orb, and the low-battery flicker over time. Each orb carries its [OrbStyle] in [Orb.visualState], rebuilt only when
 * the orb's facts change, so a frame allocates nothing once every orb has one.
 */
internal class AmbientLook {
    /** [o]'s style, up to date with its facts. */
    fun style(o: Orb): OrbStyle {
        val st = o.visualState as? OrbStyle ?: OrbStyle().also { o.visualState = it }
        st.refresh(o)
        return st
    }

    /** Runs every orb's low-battery flicker over [dtSeconds]. */
    fun step(orbs: Collection<Orb>, dtSeconds: Double) {
        for (o in orbs) style(o).step(o, dtSeconds)
    }
}

/** How one node's facts shape its orb in the ambient look; every value is neutral until a fact says otherwise. */
internal class OrbStyle {
    /** Core radius and opacity multipliers from the role. */
    var coreSize = 1.0
        private set
    var coreAlpha = 1.0
        private set

    /** Halo tint offset in degrees from the hardware model. */
    var haloHueDegrees = 0
        private set

    /** Halo size multiplier from uptime and brightness multiplier from voltage. */
    var haloScale = 1.0
        private set
    var brightness = 1.0
        private set

    /** Brightness multiplier of the low-battery flicker now, 1.0 when not flickering; see [BatteryFlicker]. */
    var flicker = 1.0
        private set

    private var flickerPhase = 0.0
    private var version = -1

    fun refresh(o: Orb) {
        if (o.factsVersion == version) return
        version = o.factsVersion
        coreSize = EventLook.coreSize(o.role)
        coreAlpha = EventLook.coreAlpha(o.role)
        haloHueDegrees = EventLook.hardwareHueDegrees(o.hardware)
        brightness = EventLook.brightness(o.voltage, o.batteryPct)
        haloScale = EventLook.haloScale(o.uptimeSeconds)
    }

    fun step(o: Orb, dtSeconds: Double) {
        val hz = BatteryFlicker.flickerHz(o.batteryPct)
        if (hz > 0.0) {
            flickerPhase = BatteryFlicker.advanceFlicker(flickerPhase, hz, dtSeconds)
            flicker = BatteryFlicker.flickerFactor(o.batteryPct, flickerPhase)
        } else {
            flicker = 1.0
        }
    }
}
