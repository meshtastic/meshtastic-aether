package org.meshtastic.aether.visual

import org.meshtastic.aether.mood.ParamValues
import org.meshtastic.aether.mood.RotationTargets
import org.meshtastic.aether.music.Texture
import org.meshtastic.aether.music.Voice
import org.meshtastic.aether.theme.SceneLight
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin

/**
 * A clock that advances by `dt / scale`: changing [scale] changes the rate and never moves the value, so no phase read
 * from it jumps.
 */
class PhaseClock {
    var scale = 1.0
        set(value) {
            field = clamp(value)
        }
    var seconds = 0.0
        private set

    fun advance(dtSeconds: Double) {
        seconds += dtSeconds / scale
    }

    companion object {
        const val MIN_SCALE = 0.25
        const val MAX_SCALE = 4.0

        /** [value] inside [MIN_SCALE]..[MAX_SCALE], or neutral 1.0 when it is not a finite number. */
        fun clamp(value: Double): Double = if (value.isFinite()) value.coerceIn(MIN_SCALE, MAX_SCALE) else 1.0
    }
}

/**
 * Smooth, phase-continuous shared state bridging the music texture, [ParamValues], time-of-day hue and link status to
 * any [VisualInstance]. All values start at neutral and ease toward live inputs so nothing jumps when parameters
 * update.
 */
class VisualAtmosphere {
    val breath = PhaseClock()
    val drift = PhaseClock()

    var anchorScale = 1.0
        private set
    var anchorPhase = 0.0
        private set

    /** The anchor ring's breath 0..1: 0.5 at rest, 8 s cycle while linked and 16 s while unlinked. */
    val anchorBreath: Double get() = (1.0 + sin(anchorPhase)) / 2.0

    var gravity = ParamValues.NEUTRAL.gravity
        private set
    var wobble = ParamValues.NEUTRAL.wobbleDegrees
        private set
    var direction = ParamValues.NEUTRAL.rotationDirection.toDouble()
        private set

    var hueShift = 0.0
        private set
    var padLevel = 0.0
        private set

    private var textureHueTarget = 0.0
    private var padTarget = 0.0
    private var fieldBreathPhase = 0.0

    /** Multiplier near 1.0 that the pad level breathes the backdrop with. */
    val fieldBreath: Double get() = 1.0 + FIELD_BREATH * padLevel * sin(fieldBreathPhase)

    /** Shifts the backdrop hue toward the sounding key and brightness, and breathes with the pad layer. */
    fun onTexture(texture: Texture) {
        val octaves = if (texture.rootHz > 0.0) ln(texture.rootHz / MIDDLE_C_HZ) / ln(2.0) else 0.0
        val pitchClass = (octaves * SEMITONES_PER_OCTAVE).mod(SEMITONES_PER_OCTAVE)
        textureHueTarget = HUE_SPAN * sin(2 * PI * pitchClass / SEMITONES_PER_OCTAVE) +
            (texture.brightness - NEUTRAL_BRIGHTNESS) * BRIGHTNESS_HUE
        padTarget = (texture.layerLevels[Voice.Pad] ?: 0f).toDouble().coerceIn(0.0, 1.0)
    }

    /** Eases all mood, texture and clock state smoothly over [dtSeconds] and advances continuous phases. */
    fun step(scene: SceneModel, dtSeconds: Double) {
        if (dtSeconds <= 0.0) return
        val params = scene.params
        val periodEase = 1.0 - exp(-dtSeconds / PERIOD_EASE_SECONDS)
        breath.scale += (params.breathPeriodScale - breath.scale) * periodEase
        drift.scale += (params.driftPeriodScale - drift.scale) * periodEase
        anchorScale = PhaseClock.clamp(anchorScale + (params.anchorPeriodScale - anchorScale) * periodEase)

        val moodEase = 1.0 - exp(-dtSeconds / MOOD_EASE_SECONDS)
        val gTarget = if (params.gravity.isFinite()) params.gravity.coerceIn(0.0, 1.0) else ParamValues.NEUTRAL_GRAVITY
        val wTarget = if (params.wobbleDegrees.isFinite()) {
            params.wobbleDegrees.coerceIn(RotationTargets.WOBBLE_MIN_DEGREES, RotationTargets.WOBBLE_MAX_DEGREES)
        } else {
            RotationTargets.NEUTRAL_WOBBLE_DEGREES
        }
        val dirTarget = if (params.rotationDirection < 0) -1.0 else 1.0
        gravity += (gTarget - gravity) * moodEase
        wobble += (wTarget - wobble) * moodEase
        direction = (direction + (dirTarget - direction) * moodEase).coerceIn(-1.0, 1.0)

        val hueTarget = textureHueTarget + timeHueOffset(scene.minuteOfDay)
        hueShift += (hueTarget - hueShift) * (1.0 - exp(-dtSeconds / HUE_TAU_SECONDS))
        padLevel += (padTarget - padLevel) * (1.0 - exp(-dtSeconds / PAD_TAU_SECONDS))

        val fieldDt = dtSeconds * scene.turnScale
        fieldBreathPhase = (fieldBreathPhase + 2 * PI * fieldDt / FIELD_BREATH_PERIOD).mod(2 * PI)
        val anchorPeriod = if (scene.linked) ANCHOR_PERIOD_SECONDS else UNLINKED_ANCHOR_PERIOD_SECONDS
        anchorPhase = (anchorPhase + 2 * PI * dtSeconds / (anchorPeriod * anchorScale)).mod(2 * PI)
        breath.advance(fieldDt)
        drift.advance(fieldDt)
    }

    /** Fills [out.top], [out.bottom] and [out.keepBlack] honoring blackout dim, saturation, hue shift and breath. */
    fun emitBackdrop(light: SceneLight, dim: Float, sat: Double, out: DisplayList) {
        out.keepBlack = light.keepBlack
        if (dim <= 0f) {
            out.top = DisplayList.BLACK
            out.bottom = DisplayList.BLACK
            return
        }
        val shade = dim * fieldBreath
        out.top = shiftColor(light.backgroundTop, hueShift, sat, shade)
        out.bottom = shiftColor(light.backgroundBottom, hueShift * BOTTOM_HUE_SCALE, sat, shade)
    }

    /** Adds the flat view's encrypted-traffic haze gradient centred at ([cx], [cy]) if visible. */
    @Suppress("LongParameterList")
    fun emitFlatHaze(
        scene: SceneModel,
        light: SceneLight,
        dim: Float,
        sat: Double,
        cx: Float,
        cy: Float,
        radius: Float,
        out: DisplayList,
    ) {
        if (scene.haze <= MIN_HAZE || dim <= 0f) return
        val color = desaturate(light.haze, sat)
        val alpha = (scene.haze * HAZE_ALPHA * dim).toFloat()
        out.haze = withAlpha(color, alpha)
        out.hazeX = cx
        out.hazeY = cy
        out.hazeRadius = radius * HAZE_SPREAD
    }

    /** Adds the spatial horizon band of encrypted-traffic haze sprites if visible. */
    @Suppress("LongParameterList")
    fun emitSpatialHaze(
        scene: SceneModel,
        light: SceneLight,
        dim: Float,
        sat: Double,
        instance: VisualInstance,
        out: DisplayList,
    ) {
        if (scene.haze <= MIN_HAZE || dim <= 0f) return
        val color = desaturate(light.haze, sat)
        val alpha = (scene.haze * HAZE_ALPHA * dim).toFloat() * scene.handover.share(instance)
        out.haze = withAlpha(color, (scene.haze * HAZE_ALPHA * dim).toFloat())
        val step = 2 * PI / SpatialLayout.HAZE_SPRITES
        val y = SpatialLayout.EYE_METERS.toFloat()
        val spread = HAZE_SPREAD * SpatialLayout.SIZE_METERS.toFloat()
        for (i in 0 until SpatialLayout.HAZE_SPRITES) {
            val x = (SpatialLayout.FAR_METERS * cos(i * step)).toFloat()
            val z = (SpatialLayout.FAR_METERS * sin(i * step)).toFloat()
            out.sprite(x, y, z, spread, color, alpha, crisp = false)
        }
    }

    private companion object {
        const val PERIOD_EASE_SECONDS = 10.0
        const val MOOD_EASE_SECONDS = 15.0
        const val HUE_TAU_SECONDS = 40.0
        const val PAD_TAU_SECONDS = 6.0
        const val ANCHOR_PERIOD_SECONDS = 8.0
        const val UNLINKED_ANCHOR_PERIOD_SECONDS = 16.0
        const val FIELD_BREATH = 0.25
        const val FIELD_BREATH_PERIOD = 11.0
        const val HUE_SPAN = 24.0
        const val BRIGHTNESS_HUE = 20.0
        const val NEUTRAL_BRIGHTNESS = 0.5
        const val MIDDLE_C_HZ = 261.6255653005986
        const val SEMITONES_PER_OCTAVE = 12.0
        const val BOTTOM_HUE_SCALE = 1.25
        const val MIN_HAZE = 0.005
        const val HAZE_ALPHA = 0.12
        const val HAZE_SPREAD = 1.4f
    }
}
