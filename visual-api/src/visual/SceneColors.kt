package org.meshtastic.aether.visual

import org.meshtastic.aether.theme.SceneLight

/** Hue turns of -32..31 whole degrees fit in the low 6 bits of a cache key, offset to 0..63. */
private const val HUE_KEY_BITS = 6
private const val HUE_KEY_OFFSET = 32

/** Maximum cached node colors and shifted entries so 24/7 broker runs stay bounded. */
private const val MAX_CACHE = 4096

/** Node colors against the light's background, cached so a frame does not allocate; a new light starts over. */
class SceneColors {
    private var light: SceneLight? = null
    private var background = NEUTRAL_950
    private val colors = LinkedHashMap<Long, Int>()
    private val shifted = LinkedHashMap<Long, Int>()

    fun use(light: SceneLight) {
        if (light == this.light) return
        this.light = light
        background = rgbOf(light.backgroundTop)
        colors.clear()
        shifted.clear()
    }

    fun node(node: Long): Int =
        colors[node] ?: nodeRgb(node, background).toColor().also { putBounded(colors, node, it) }

    /** Our own node's color when known, else the light's anchor color. */
    fun anchor(scene: SceneModel, light: SceneLight): Int =
        scene.anchor?.let { node(it.node) } ?: light.anchor

    /** [node]'s color with its hue turned by [deg] whole degrees (-32..31). */
    fun shifted(node: Long, deg: Int): Int = if (deg == 0) {
        node(node)
    } else {
        val key = (node shl HUE_KEY_BITS) or (deg + HUE_KEY_OFFSET).toLong()
        shifted[key] ?: shiftColor(node(node), deg.toDouble(), 1.0, 1.0).also { putBounded(shifted, key, it) }
    }

    private fun putBounded(map: LinkedHashMap<Long, Int>, key: Long, value: Int) {
        if (map.size >= MAX_CACHE) map.remove(map.keys.first())
        map[key] = value
    }
}

private fun Rgb.toColor(): Int =
    DisplayList.argb(r.toFloat() / CHANNEL_MAX, g.toFloat() / CHANNEL_MAX, b.toFloat() / CHANNEL_MAX)
