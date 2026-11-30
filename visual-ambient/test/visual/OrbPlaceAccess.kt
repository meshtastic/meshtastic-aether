package org.meshtastic.aether.visual

/** Where the ambient look puts an orb, read as if on the orb, for tests of the layout and the orbital field. */
internal val Orb.at: OrbPlace
    get() = (visualState(AmbientVisual) as? OrbStyle ?: OrbStyle(this).also { setVisualState(AmbientVisual, it) }).place

internal var Orb.x: Double
    get() = at.x
    set(v) {
        at.x = v
    }
internal var Orb.y: Double
    get() = at.y
    set(v) {
        at.y = v
    }
internal var Orb.z: Double
    get() = at.z
    set(v) {
        at.z = v
    }
internal var Orb.shownX: Double
    get() = at.shownX
    set(v) {
        at.shownX = v
    }
internal var Orb.shownY: Double
    get() = at.shownY
    set(v) {
        at.shownY = v
    }
internal var Orb.shownZ: Double
    get() = at.shownZ
    set(v) {
        at.shownZ = v
    }
internal var Orb.placed: Boolean
    get() = at.placed
    set(v) {
        at.placed = v
    }
internal val Orb.phOx: Double get() = at.phOx
internal val Orb.phOy: Double get() = at.phOy
internal val Orb.phVx: Double get() = at.phVx
internal val Orb.phVy: Double get() = at.phVy
internal val Orb.zOffset: Double get() = at.zOffset
