package org.meshtastic.aether.visual

// The ambient look's sizes and opacities, as fractions of the scene radius where they are sizes.

/** The haze is drawn only when it is above this, spread this many scene radii. */
internal const val MIN_HAZE = 0.005
internal const val HAZE_SPREAD = 1.4f

/** The haze's opacity at its centre for a full haze of 1. */
internal const val HAZE_ALPHA = 0.12

/** The anchor ring breathes from 0.9 to 1.1 of its size. */
internal const val ANCHOR_RING_REST = 0.9f
internal const val ANCHOR_RING_BREATH = 0.2f

// Orb sizes as fractions of the scene radius; the halo sprite fades to nothing over three halo radii.
internal const val HALO_RADIUS = 0.04f
internal const val HALO_SPRITE_SPREAD = 3f
internal const val CORE_RADIUS = 0.008f
internal const val CORE_REST = 0.9f
internal const val CORE_GLOW_GROWTH = 0.6f

/** A pulse draws a trail this much of its path long, fainter once it arrives. */
internal const val PULSE_TAIL = 0.25f
internal const val PULSE_ALPHA = 0.85f
internal const val ARRIVED_PULSE_ALPHA = 0.4f

internal const val RIPPLE_ALPHA = 0.8f
internal const val ECHO_RIPPLE_ALPHA = 0.35f
internal const val RIPPLE_REACH = 0.12f
internal const val RIPPLE_REACH_PER_STRENGTH = 0.25f

/** A dashed ring is this many dashes with a gap after each. */
internal const val DASH_COUNT = 16

private const val ANCHOR_RING_ALPHA = 0.25f
private const val ANCHOR_RING_BREATH_ALPHA = 0.15f
private const val ANCHOR_FILL_ALPHA = 0.10f
private const val ANCHOR_FILL_BREATH_ALPHA = 0.08f

/** Anchor ring stroke opacity: 0.25 to 0.4 with the breath, a ring that is felt more than read. */
internal fun anchorRingAlpha(breath: Float): Float =
    ANCHOR_RING_ALPHA + ANCHOR_RING_BREATH_ALPHA * breath.coerceIn(0f, 1f)

/** Opacity of the soft fill inside the anchor ring. */
internal fun anchorFillAlpha(breath: Float): Float =
    ANCHOR_FILL_ALPHA + ANCHOR_FILL_BREATH_ALPHA * breath.coerceIn(0f, 1f)
