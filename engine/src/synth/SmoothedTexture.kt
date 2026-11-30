package org.meshtastic.aether.synth

import org.meshtastic.aether.music.Texture
import org.meshtastic.aether.music.Voice
import kotlin.math.abs
import kotlin.math.exp

/** Time constant of the glide toward each new [Texture]. */
private const val SMOOTH_SECONDS = 2.0f

/** Distance below which a glide snaps to its target so a fade to zero never stalls in subnormals. */
private const val SNAP_EPS = 1e-6f

// The texture the synth starts from, before the composer sends one.
private const val START_BRIGHTNESS = 0.5f
private const val START_REVERB_SIZE = 0.5f
private const val START_REVERB_WET = 0.35f
private const val START_DETUNE = 0.2f
private const val START_ROOT_HZ = 130.81f
private const val MIN_ROOT_HZ = 40f
private const val MAX_ROOT_HZ = 880f

/** The synth's global sound character, gliding toward the latest [Texture] so a change never steps. */
class SmoothedTexture(private val sampleRate: Int) {
    private val kinds = Voice.entries.toTypedArray()

    var brightness = START_BRIGHTNESS
        private set
    var reverbSize = START_REVERB_SIZE
        private set
    var reverbWet = START_REVERB_WET
        private set
    var detune = START_DETUNE
        private set
    var shimmer = 0f
        private set
    var noise = 0f
        private set
    var rootHz = START_ROOT_HZ
        private set
    private val layer = FloatArray(kinds.size) { 1f }

    private var tBrightness = brightness
    private var tReverbSize = reverbSize
    private var tReverbWet = reverbWet
    private var tDetune = detune
    private var tShimmer = shimmer
    private var tNoise = noise
    private var tRootHz = rootHz
    private val tLayer = FloatArray(kinds.size) { 1f }

    /** Level of the [kind] layer, 0..1. */
    fun layer(kind: Voice): Float = layer[kind.ordinal]

    /** Aims the glide at [t], with every field clamped to 0..1 and NaN read as 0. */
    fun setTargets(t: Texture) {
        tBrightness = unit(t.brightness)
        tReverbSize = unit(t.reverbSize)
        tReverbWet = unit(t.reverbWet)
        tDetune = unit(t.detune)
        tShimmer = unit(t.shimmer)
        tNoise = unit(t.noise)
        val hz = t.rootHz.toFloat()
        if (hz == hz && hz > 0f) tRootHz = clamp(hz, MIN_ROOT_HZ, MAX_ROOT_HZ)
        for (i in kinds.indices) tLayer[i] = unit(t.layerLevels[kinds[i]] ?: 1f)
    }

    /** Jumps straight to the targets. */
    fun applyNow() {
        brightness = tBrightness
        reverbSize = tReverbSize
        reverbWet = tReverbWet
        detune = tDetune
        shimmer = tShimmer
        noise = tNoise
        rootHz = tRootHz
        for (i in layer.indices) layer[i] = tLayer[i]
    }

    /** Glides [frames] further toward the targets. */
    fun ease(frames: Int) {
        val smooth = 1f - exp(-frames.toFloat() / (sampleRate * SMOOTH_SECONDS))
        brightness = step(brightness, tBrightness, smooth)
        reverbSize = step(reverbSize, tReverbSize, smooth)
        reverbWet = step(reverbWet, tReverbWet, smooth)
        detune = step(detune, tDetune, smooth)
        shimmer = step(shimmer, tShimmer, smooth)
        noise = step(noise, tNoise, smooth)
        rootHz = step(rootHz, tRootHz, smooth)
        for (i in layer.indices) layer[i] = step(layer[i], tLayer[i], smooth)
    }

    private fun step(current: Float, target: Float, smooth: Float): Float {
        val next = current + (target - current) * smooth
        return if (abs(target - next) < SNAP_EPS) target else next
    }

    private fun unit(x: Float): Float = if (x != x) 0f else clamp(x, 0f, 1f)
}
