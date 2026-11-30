package org.meshtastic.aether.theme

import org.meshtastic.aether.visual.SceneModel

/**
 * Every color the scene draws at one brightness level, as opaque ARGB; the app's brightness slider picks it.
 * [dimFloor] is the dimmest the scene gets at the deepest night (1.0 is never dimmed). [keepBlack] marks a level whose
 * black must stay off, so it is drawn without dither. [gain] scales the whole scene's light, 0 to 1.
 */
data class SceneLight(
    val backgroundTop: Int,
    val backgroundBottom: Int,
    val haze: Int,
    val edge: Int,
    val anchor: Int,
    val text: Int,
    val dimFloor: Double,
    val keepBlack: Boolean = false,
    val gain: Double = 1.0,
) {
    /**
     * Scene brightness multiplier at [minuteOfDay]: [gain] from 07:00 to 22:00, [gain] times [dimFloor] from 00:00 to
     * 05:00.
     */
    fun dim(minuteOfDay: Int): Double {
        val dimmed = SceneModel.nightDim(minuteOfDay) - SceneModel.NIGHT_DIM_MIN
        val night = (dimmed / (1.0 - SceneModel.NIGHT_DIM_MIN)).coerceIn(0.0, 1.0)
        return gain.coerceIn(0.0, 1.0) * (dimFloor + (1.0 - dimFloor) * night)
    }
}
