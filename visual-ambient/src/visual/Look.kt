package org.meshtastic.aether.visual

/** No orb, core or halo, is ever drawn more opaque than this: a flash keeps its hue instead of burning to white. */
const val ORB_ALPHA_CAP = 0.7f

/** Opacity of the small crisp core for a glow 0..1; at the idle floor it stays at least 0.2. */
fun orbCoreAlpha(glow: Double): Float = glow.toFloat().coerceIn(0f, ORB_ALPHA_CAP)

/** How much of the glow the halo's centre takes. */
private const val HALO_GLOW_SHARE = 0.3

/** Opacity at the centre of the faint halo for a glow 0..1, never above half the cap. */
fun orbHaloAlpha(glow: Double): Float = (glow * HALO_GLOW_SHARE).toFloat().coerceIn(0f, ORB_ALPHA_CAP / 2)
