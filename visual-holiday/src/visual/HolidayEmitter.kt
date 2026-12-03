package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.theme.SceneLight

/**
 * Fills a [DisplayList] with the holiday tree through a [TreeSpace]: winter night backdrop and gently drifting snow,
 * layered pine boughs and garland, neighbor tinsel links, our own node as a breathing star topper, glowing node
 * ornaments and festive packet ripples. Allocates nothing on a steady frame.
 */
internal class HolidayEmitter(private val instance: HolidayInstance) {
    private val colors = SceneColors()
    private val placeA = Placed()
    private val placeB = Placed()
    private val starPlace = Placed()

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
    private var orbCount = 0
    private var sat = 1.0

    fun emit(scene: SceneModel, light: SceneLight, space: TreeSpace, out: DisplayList) {
        colors.use(light)
        out.clear()
        val dim = light.dim(scene.minuteOfDay).toFloat()
        sat = scene.saturation
        val atmo = instance.atmosphere
        val share = scene.handover.share(instance)

        // 1. Backdrop, encrypted haze and drifting snow.
        atmo.emitBackdrop(light, dim, sat, out)
        space.haze(scene, light, dim, sat, instance, atmo, out)
        space.emitSnow(instance.snowSeconds, atmo.drift.seconds, dim, sat, share, out)
        out.endGroup(ScenePasses.BACKGROUND)

        // 2. Pine tree silhouette, garland and neighbor tinsel links.
        val breath = atmo.anchorBreath.toFloat()
        space.emitTree(instance.spinAngle, breath, dim, sat, share, out)
        emitLinks(scene, space, dim, out)
        out.endGroup(ScenePasses.EDGES)

        // 3. Star topper (our own node, the anchor).
        emitStar(scene, light, space, atmo, dim, out)
        out.endGroup(ScenePasses.ANCHOR)

        // 4. Collect ornaments once and emit soft halos then crisp ornament bulbs.
        collectOrnaments(scene, space)
        emitOrnaments(space, dim, out)

        // 5. Travelling pulses and packet ripples.
        emitPulses(scene, space, dim, out)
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
                space.placeOrnament(oa, instance.spinAngle, placeA)
                space.placeOrnament(ob, instance.spinAngle, placeB)
                val color = desaturate(colors.node(e.a), sat)
                out.line(placeA, placeB, color, alpha, stroke)
            }
        }
    }

    @Suppress("LongParameterList")
    private fun emitStar(
        scene: SceneModel,
        light: SceneLight,
        space: TreeSpace,
        atmo: VisualAtmosphere,
        dim: Float,
        out: DisplayList,
    ) {
        if (!scene.handover.draws(instance, scene.anchor?.node ?: ANCHORLESS)) return
        space.placeStar(starPlace)
        val breath = atmo.anchorBreath.toFloat()
        val color = desaturate(colors.anchor(scene, light), sat)
        val rayAlpha = ((STAR_RAY_REST + STAR_RAY_BREATH * breath) * dim).coerceIn(0f, 1f)
        val ringAlpha = ((STAR_RING_REST + STAR_RING_BREATH * breath) * dim).coerceIn(0f, 1f)
        val haloAlpha = ((STAR_HALO_REST + STAR_HALO_BREATH * breath) * dim).coerceIn(0f, 1f)
        val coreAlpha = ((STAR_CORE_REST + STAR_CORE_BREATH * breath) * dim).coerceIn(0f, 1f)

        space.emitStarRays(starPlace, breath, color, rayAlpha, out)
        val ringRadius = space.unit * STAR_RING_RADIUS * (RING_BREATH_REST + RING_BREATH_SPAN * breath)
        out.ring(starPlace, ringRadius, space.dp * STAR_RING_STROKE_DP, color, ringAlpha, dashes = 0)
        out.sprite(starPlace, space.unit * STAR_HALO_RADIUS, color, haloAlpha, crisp = false)
        out.sprite(starPlace, maxOf(space.minBulb, space.unit * STAR_CORE_RADIUS), color, coreAlpha, crisp = true)
    }

    private fun collectOrnaments(scene: SceneModel, space: TreeSpace) {
        orbCount = 0
        for (o in scene.orbs) {
            val ornament = o.visualState(HolidayVisual) as? Ornament
            if (ornament == null || !scene.handover.draws(instance, o.node)) continue
            space.placeOrnament(ornament, instance.spinAngle, placeA)
            val st = ornament.style
            st.refresh(o)
            val glow = maxOf(scene.glow(o).toFloat(), ornament.flare.toFloat())
            val twinkle = ornament.twinkle(instance.seconds)
            val lift = (st.brightness * st.flicker * twinkle).toFloat()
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
            )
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
        orbCount++
    }

    private fun emitOrnaments(space: TreeSpace, dim: Float, out: DisplayList) {
        for (i in 0 until orbCount) {
            val g = orbGlow[i]
            val scaled = space.unit * (HALO_RADIUS + HALO_GROWTH * g) * orbHaloScale[i]
            val radius = maxOf(space.minBulb * HALO_MIN_MULT, scaled)
            val alpha = ((HALO_REST + HALO_GLOW * g) * orbLift[i] * dim).coerceIn(0f, 1f)
            out.sprite(orbX[i], orbY[i], orbZ[i], radius, orbHaloColor[i], alpha, crisp = false)
        }
        out.endGroup(ScenePasses.HALOS, lowResSoft = true)
        for (i in 0 until orbCount) {
            val g = orbGlow[i]
            val radius = maxOf(space.minBulb, space.unit * (BULB_RADIUS + BULB_GROWTH * g) * orbCoreScale[i])
            val alpha = ((BULB_REST + (1f - BULB_REST) * g) * orbCoreAlpha[i] * orbLift[i] * dim).coerceIn(0f, 1f)
            out.sprite(orbX[i], orbY[i], orbZ[i], radius, orbColor[i], alpha, crisp = true)
        }
        out.endGroup(ScenePasses.CORES)
    }

    private fun emitPulses(scene: SceneModel, space: TreeSpace, dim: Float, out: DisplayList) {
        if (dim > 0f) {
            for (p in scene.pulses) {
                emitPulse(scene, p, space, dim, out)
            }
        }
        out.endGroup(ScenePasses.PULSES)
    }

    private fun emitPulse(scene: SceneModel, p: Pulse, space: TreeSpace, dim: Float, out: DisplayList) {
        val oa = drawn(scene, p.fromNode)
        val t = scene.progress(p)
        val alpha = (PULSE_ALPHA * (1.0 - t) * dim).toFloat().coerceIn(0f, 1f)
        if (oa == null || alpha <= 0f) return
        val toNode = p.toNode
        val ob = if (toNode == null) null else drawn(scene, toNode)
        if (toNode != null && ob == null) return
        if (ob == null) space.placeStar(placeB) else space.placeOrnament(ob, instance.spinAngle, placeB)
        space.placeOrnament(oa, instance.spinAngle, placeA)
        starPlace.lerp(placeA, placeB, t)
        val color = desaturate(colors.node(p.colorNode), sat)
        val radius = maxOf(space.minBulb, space.unit * PULSE_RADIUS)
        out.sprite(starPlace, radius, color, alpha, crisp = true)
    }

    private fun emitRipples(scene: SceneModel, light: SceneLight, space: TreeSpace, dim: Float, out: DisplayList) {
        for (r in scene.ripples) {
            val t = scene.progress(r).toFloat()
            val alpha = (RING_ALPHA * r.strength * (1f - t) * (1f - t) * dim / (1 + r.echo)).coerceIn(0f, 1f)
            val ornament = if (alpha > 0f) drawn(scene, r.node) else null
            if (ornament == null) continue
            space.placeOrnament(ornament, instance.spinAngle, placeA)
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
        const val STAR_RAY_REST = 0.55f
        const val STAR_RAY_BREATH = 0.32f
        const val STAR_RING_REST = 0.36f
        const val STAR_RING_BREATH = 0.26f
        const val STAR_HALO_REST = 0.26f
        const val STAR_HALO_BREATH = 0.16f
        const val STAR_CORE_REST = 0.78f
        const val STAR_CORE_BREATH = 0.22f
        const val STAR_RING_RADIUS = 0.026f
        const val STAR_RING_STROKE_DP = 1.1f
        const val STAR_HALO_RADIUS = 0.075f
        const val STAR_CORE_RADIUS = 0.011f
        const val RING_BREATH_REST = 0.9f
        const val RING_BREATH_SPAN = 0.2f
        const val HALO_MIN_MULT = 2.6f
        const val HALO_RADIUS = 0.022f
        const val HALO_GROWTH = 0.028f
        const val HALO_REST = 0.24f
        const val HALO_GLOW = 0.34f
        const val BULB_RADIUS = 0.0085f
        const val BULB_GROWTH = 0.007f
        const val BULB_REST = 0.52f
        const val PULSE_ALPHA = 0.75
        const val PULSE_RADIUS = 0.006f
        const val RING_START = 0.01f
        const val RING_GROWTH = 0.09f
        const val RING_ALPHA = 0.58f
        const val RING_WIDTH_SCALE = 0.7
    }
}
