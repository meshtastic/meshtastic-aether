package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.theme.SceneLight
import kotlin.math.PI

/**
 * Fills a [DisplayList] with the holiday tree through a [TreeSpace]: winter night backdrop and drifting snow, the
 * evergreen with the snow settled on it, neighbor tinsel links, our own node as a breathing light on the leader,
 * glowing node ornaments on the boughs and festive packet ripples. Allocates nothing on a steady frame.
 */
internal class HolidayEmitter(private val instance: HolidayInstance) {
    private val colors = SceneColors()
    private val placeA = Placed()
    private val placeB = Placed()
    private val anchorPlace = Placed()
    private val pulsePlace = Placed()
    private val look = TreeLook()
    private val halos = HaloGate()

    private var orbX = FloatArray(INITIAL_ORBS)
    private var orbY = FloatArray(INITIAL_ORBS)
    private var orbZ = FloatArray(INITIAL_ORBS)
    private var orbGlow = FloatArray(INITIAL_ORBS)
    private var orbColor = IntArray(INITIAL_ORBS)
    private var orbHaloColor = IntArray(INITIAL_ORBS)
    private var orbCoreScale = FloatArray(INITIAL_ORBS)
    private var orbHaloScale = FloatArray(INITIAL_ORBS)
    private var orbLift = FloatArray(INITIAL_ORBS)
    private var orbCoreAlpha = FloatArray(INITIAL_ORBS)
    private var orbFade = FloatArray(INITIAL_ORBS)
    private var orbScale = FloatArray(INITIAL_ORBS)
    private var orbLit = BooleanArray(INITIAL_ORBS)
    private var orbCount = 0
    private var sat = 1.0

    /** 0 on a crowd .. 1 on a handful of nodes: their ornaments are drawn full size and bright. */
    private var sparse = 0f

    fun emit(scene: SceneModel, light: SceneLight, space: TreeSpace, out: DisplayList) {
        colors.use(light)
        out.clear()
        val dim = light.dim(scene.minuteOfDay).toFloat()
        sat = scene.saturation
        val atmo = instance.atmosphere
        val share = scene.handover.share(instance)

        look.gate = dim * share
        look.sat = sat
        look.breath = atmo.anchorBreath.toFloat()
        look.snowSeconds = instance.snowSeconds
        look.driftSeconds = atmo.drift.seconds
        space.turn(instance.spinAngle, instance.swayClock)

        // 1. Backdrop, encrypted haze and drifting snow.
        atmo.emitBackdrop(light, dim, sat, out)
        space.haze(scene, light, dim, sat, instance, atmo, out)
        space.emitSnow(look, out)
        out.endGroup(ScenePasses.BACKGROUND)

        // 2. The evergreen with its settled snow, and neighbor tinsel links.
        space.emitTree(look, instance.snow, out)
        emitLinks(scene, space, dim, out)
        out.endGroup(ScenePasses.EDGES, lowResSoft = true)

        // 3. Our own node, the anchor, as the top light.
        emitAnchor(scene, light, space, dim, out)
        out.endGroup(ScenePasses.ANCHOR)

        // 4. Collect ornaments once, back-facing ones first, and emit soft halos then crisp ornament bulbs.
        orbCount = 0
        if (space.layered) collectOrnaments(scene, space, back = true)
        collectOrnaments(scene, space, back = false)
        emitOrnaments(space, dim, out)

        // 5. Travelling pulses and packet ripples.
        if (dim > 0f) {
            for (p in scene.pulses) emitPulse(scene, p, space, dim, out)
        }
        out.endGroup(ScenePasses.PULSES)
        emitRipples(scene, light, space, dim, out)
    }

    private fun emitLinks(scene: SceneModel, space: TreeSpace, dim: Float, out: DisplayList) {
        if (dim <= 0f) return
        val stroke = space.dp * LINK_STROKE_DP
        for (e in scene.edges) {
            val oa = drawn(scene, e.a)
            val ob = if (oa != null) drawn(scene, e.b) else null
            val alpha = if (ob != null) (LINK_ALPHA * scene.edgeStrength(e).toFloat() * dim).coerceIn(0f, 1f) else 0f
            if (oa != null && ob != null && alpha > 0f) {
                space.placeOrnament(oa, placeA)
                space.placeOrnament(ob, placeB)
                val color = desaturate(colors.node(e.a), sat)
                out.line(placeA, placeB, color, alpha, stroke)
            }
        }
    }

    private fun emitAnchor(
        scene: SceneModel,
        light: SceneLight,
        space: TreeSpace,
        dim: Float,
        out: DisplayList,
    ) {
        if (!scene.handover.draws(instance, scene.anchor?.node ?: ANCHORLESS)) return
        val breath = look.breath
        space.placeAnchor(anchorPlace)
        val color = desaturate(colors.anchor(scene, light), sat)
        val haloAlpha = ((ANCHOR_HALO_REST + ANCHOR_HALO_BREATH * breath) * dim).coerceIn(0f, 1f)
        val coreAlpha = ((ANCHOR_CORE_REST + ANCHOR_CORE_BREATH * breath) * dim).coerceIn(0f, 1f)
        space.project(0f, 0.0, ANCHOR_TAPER_T, placeB)
        out.line(anchorPlace, placeB, color, coreAlpha, space.dp * ANCHOR_BEAM_DP)
        out.sprite(anchorPlace, space.unit * ANCHOR_HALO_RADIUS, color, haloAlpha, crisp = false)
        val core = maxOf(space.minBulb * 2f, space.unit * ANCHOR_CORE_RADIUS)
        out.sprite(anchorPlace, core, color, coreAlpha, crisp = true)
    }

    private fun collectOrnaments(scene: SceneModel, space: TreeSpace, back: Boolean) {
        for (o in scene.orbs) {
            val ornament = drawn(scene, o.node)
            if (ornament != null) space.placeOrnament(ornament, placeA)
            if (ornament != null && (space.layered && space.facing(ornament.angle) < 0.0) == back) {
                val st = ornament.style
                st.refresh(o)
                val glow = maxOf(scene.glow(o).toFloat(), ornament.flare.toFloat())
                val lift = (st.brightness * st.flicker * ornament.twinkle(instance.seconds)).toFloat()
                val color = desaturate(colors.node(o.node), sat)
                val haloColor = if (st.haloHueDegrees == 0) {
                    color
                } else {
                    desaturate(colors.shifted(o.node, st.haloHueDegrees), sat)
                }
                saveOrnament(
                    x = placeA.x.toFloat(),
                    y = placeA.y.toFloat(),
                    z = placeA.z.toFloat(),
                    glow = glow,
                    color = color,
                    haloColor = haloColor,
                    coreScale = st.coreSize.toFloat(),
                    haloScale = st.haloScale.toFloat(),
                    lift = lift,
                    coreAlpha = st.coreAlpha.toFloat(),
                    fade = space.fadeAt(ornament.angle),
                    scale = placeA.scale.toFloat(),
                )
            }
        }
    }

    @Suppress("LongParameterList")
    private fun saveOrnament(
        x: Float,
        y: Float,
        z: Float,
        glow: Float,
        color: Int,
        haloColor: Int,
        coreScale: Float,
        haloScale: Float,
        lift: Float,
        coreAlpha: Float,
        fade: Float,
        scale: Float,
    ) {
        if (orbCount == orbX.size) {
            val next = orbX.size * 2
            orbX = orbX.copyOf(next)
            orbY = orbY.copyOf(next)
            orbZ = orbZ.copyOf(next)
            orbGlow = orbGlow.copyOf(next)
            orbColor = orbColor.copyOf(next)
            orbHaloColor = orbHaloColor.copyOf(next)
            orbCoreScale = orbCoreScale.copyOf(next)
            orbHaloScale = orbHaloScale.copyOf(next)
            orbLift = orbLift.copyOf(next)
            orbCoreAlpha = orbCoreAlpha.copyOf(next)
            orbFade = orbFade.copyOf(next)
            orbScale = orbScale.copyOf(next)
            orbLit = orbLit.copyOf(next)
        }
        orbX[orbCount] = x
        orbY[orbCount] = y
        orbZ[orbCount] = z
        orbGlow[orbCount] = glow
        orbColor[orbCount] = color
        orbHaloColor[orbCount] = haloColor
        orbCoreScale[orbCount] = coreScale
        orbHaloScale[orbCount] = haloScale
        orbLift[orbCount] = lift
        orbCoreAlpha[orbCount] = coreAlpha
        orbFade[orbCount] = fade
        orbScale[orbCount] = scale
        orbCount++
    }

    private fun emitOrnaments(space: TreeSpace, dim: Float, out: DisplayList) {
        val r0 = space.unit * BULB_RADIUS
        val shrink = ornamentScale(orbCount, space.area, r0)
        sparse = ((shrink - 1f) / (MAX_GROWTH - 1f)).coerceIn(0f, 1f)
        halos.begin(orbGlow, orbCount)
        var lit = 0
        for (i in 0 until orbCount) {
            orbLit[i] = halos.admits(orbGlow[i])
            if (orbLit[i]) lit++
        }
        val poolR = POOL_MIN_MULT * r0 * shrink
        val poolCover = lit * PI.toFloat() * poolR * poolR / space.area
        val idleKeep = if (poolCover > POOL_COVER) POOL_COVER / poolCover else 1f
        for (i in orbCount - 1 downTo 0) {
            if (!orbLit[i]) continue
            val g = heardLevel(orbGlow[i])
            val core = coreRadius(space, i, shrink)
            val fade = orbFade[i] * dim
            val poolAlpha = (POOL_REST * idleKeep * (1f + sparse) + POOL_GLOW * g) * orbLift[i] * fade * space.poolGain
            val poolRadius = core * (POOL_MIN_MULT + POOL_GLOW_MULT * g)
            out.sprite(orbX[i], orbY[i], orbZ[i], poolRadius, orbColor[i], poolAlpha.coerceIn(0f, 1f), crisp = false)
            val radius = minOf(core * HALO_MAX_MULT, core * (HALO_MIN_MULT + HALO_GLOW_MULT * g))
            val alpha = ((HALO_REST + HALO_GLOW * g) * orbLift[i] * fade).coerceIn(0f, 1f)
            out.sprite(orbX[i], orbY[i], orbZ[i], radius, orbHaloColor[i], alpha, crisp = false)
        }
        out.endGroup(ScenePasses.HALOS, lowResSoft = true)
        for (i in 0 until orbCount) {
            val g = orbGlow[i]
            val body = orbCoreAlpha[i] + (1f - orbCoreAlpha[i]) * sparse
            val lift = orbLift[i] + (1f - orbLift[i]) * sparse * SPARSE_LIFT
            val rest = BULB_REST + (SPARSE_REST - BULB_REST) * sparse
            val alpha = ((rest + (1f - rest) * g) * body * lift * orbFade[i] * dim).coerceIn(0f, 1f)
            out.sprite(orbX[i], orbY[i], orbZ[i], coreRadius(space, i, shrink), orbColor[i], alpha, crisp = true)
            val h = heardLevel(g)
            if (orbLit[i] && h > PIP_MIN) {
                val pip = DisplayList.mix(orbColor[i], WHITE, PIP_WHITE)
                val pipAlpha = (h * orbFade[i] * dim).coerceIn(0f, 1f)
                val pipRadius = coreRadius(space, i, shrink) * PIP_RADIUS
                out.sprite(orbX[i], orbY[i], orbZ[i], pipRadius, pip, pipAlpha, crisp = true)
            }
        }
        out.endGroup(ScenePasses.CORES)
    }

    private fun coreRadius(space: TreeSpace, i: Int, shrink: Float): Float {
        val own = orbCoreScale[i]
        val coreScale = own + (maxOf(own, 1f) - own) * sparse
        val base = space.unit * (BULB_RADIUS + BULB_GROWTH * orbGlow[i]) * coreScale * shrink * orbScale[i]
        return maxOf(space.minBulb, base)
    }

    private fun emitPulse(scene: SceneModel, p: Pulse, space: TreeSpace, dim: Float, out: DisplayList) {
        val oa = drawn(scene, p.fromNode)
        val t = scene.progress(p)
        val alpha = (PULSE_ALPHA * (1.0 - t) * dim).toFloat().coerceIn(0f, 1f)
        if (oa == null || alpha <= 0f) return
        val toNode = p.toNode
        val ob = if (toNode == null) null else drawn(scene, toNode)
        if (toNode != null && ob == null) return
        if (ob == null) space.placeAnchor(placeB) else space.placeOrnament(ob, placeB)
        space.placeOrnament(oa, placeA)
        pulsePlace.lerp(placeA, placeB, t)
        val color = desaturate(colors.node(p.colorNode), sat)
        val radius = maxOf(space.minBulb, space.unit * PULSE_RADIUS)
        out.sprite(pulsePlace, radius, color, alpha, crisp = true)
    }

    private fun emitRipples(scene: SceneModel, light: SceneLight, space: TreeSpace, dim: Float, out: DisplayList) {
        for (r in scene.ripples) {
            val t = scene.progress(r).toFloat()
            val alpha = (RING_ALPHA * r.strength * (1f - t) * (1f - t) * dim / (1 + r.echo)).coerceIn(0f, 1f)
            val ornament = if (alpha > 0f) drawn(scene, r.node) else null
            if (ornament == null) continue
            space.placeOrnament(ornament, placeA)
            val radius = space.unit * (RING_START + RING_GROWTH * scene.spread(r).toFloat())
            val hue = RippleLook.hueDegrees(r)
            val base = if (r.kind == PacketKind.Other) light.text else colors.shifted(r.node, hue)
            val color = cool(desaturate(base, sat), RippleLook.coolMix(r))
            val rawWidth = RippleLook.rippleWidthDp(r.kind, RippleLook.widthTrim(r), t.toDouble())
            val widthDp = (rawWidth * RING_WIDTH_SCALE).toFloat()
            val dashes = if (RippleLook.style(r) == RingStyle.Dashed) RippleLook.DASH_COUNT else 0
            out.ring(placeA, radius, space.dp * widthDp, color, alpha, dashes)
        }
        out.endGroup(ScenePasses.RIPPLES)
    }

    private fun drawn(scene: SceneModel, node: Long): Ornament? {
        val ornament = scene.orb(node)?.visualState(HolidayVisual) as? Ornament
        return if (ornament != null && scene.handover.draws(instance, node)) ornament else null
    }

    private companion object {
        const val INITIAL_ORBS = 64
        const val ANCHORLESS = 0L
        const val LINK_STROKE_DP = 0.75f
        const val LINK_ALPHA = 0.22f
        const val ANCHOR_HALO_REST = 0.5f
        const val ANCHOR_HALO_BREATH = 0.2f
        const val ANCHOR_CORE_REST = 0.85f
        const val ANCHOR_CORE_BREATH = 0.15f
        const val ANCHOR_TAPER_T = 0.05f
        const val ANCHOR_BEAM_DP = 2f
        const val ANCHOR_HALO_RADIUS = 0.065f
        const val ANCHOR_CORE_RADIUS = 0.009f
        const val WHITE = -1
        const val SPARSE_LIFT = 0.6f
        const val SPARSE_REST = 0.9f
        const val POOL_COVER = 0.5f
        const val POOL_REST = 0.14f
        const val POOL_GLOW = 0.4f
        const val POOL_MIN_MULT = 6f
        const val POOL_GLOW_MULT = 3f
        const val PIP_MIN = 0.05f
        const val PIP_WHITE = 0.75f
        const val PIP_RADIUS = 0.55f
        const val HALO_MAX_MULT = 2.2f
        const val HALO_MIN_MULT = 1.6f
        const val HALO_GLOW_MULT = 0.6f
        const val HALO_REST = 0.22f
        const val HALO_GLOW = 0.34f
        const val BULB_RADIUS = 0.0085f
        const val BULB_GROWTH = 0.006f
        const val BULB_REST = 0.55f
        const val PULSE_ALPHA = 0.75
        const val PULSE_RADIUS = 0.006f
        const val RING_START = 0.01f
        const val RING_GROWTH = 0.09f
        const val RING_ALPHA = 0.58f
        const val RING_WIDTH_SCALE = 0.7
    }
}

private const val IDLE_CEIL = 0.35f

/** 0 at or below the idle glow ceiling .. 1 at a fresh packet, so quiet ornaments never read as heard. */
private fun heardLevel(glow: Float): Float = ((glow - IDLE_CEIL) / (1f - IDLE_CEIL)).coerceIn(0f, 1f)
