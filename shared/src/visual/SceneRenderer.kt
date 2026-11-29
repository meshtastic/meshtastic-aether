package org.meshtastic.aether.visual

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.readyToDraw
import org.meshtastic.aether.theme.AmbientPalette
import org.meshtastic.aether.ui.AmbientEngine
import kotlin.math.ceil
import kotlin.math.sqrt

private const val DITHER_SIZE = 96
private const val DITHER_SEED = 77L

/**
 * The dither's strength, baked into the tile: a per-draw alpha on the shader brush costs a full-screen offscreen pass
 * on a weak GPU. White at two of 255 lifts a dark pixel by up to two code values and black leaves it, enough to break
 * a band and no more.
 */
private const val DITHER_ALPHA_CODE = 2
private const val ALPHA_SHIFT = 24
private const val WHITE_RGB = 0xFFFFFF
private const val WHITE_SHARE = 0.5

/** The background gradient sways around the centre; [SceneModel.sway] integrates its phase. */
private const val GRADIENT_CENTER = 0.5f
private const val BOTTOM_HUE_OFFSET_DEG = 20.0

internal const val MIN_HAZE = 0.005
internal const val HAZE_SPREAD = 1.4f

/** The haze's opacity at its centre for a full haze of 1. */
internal const val HAZE_ALPHA = 0.12

/** The anchor ring's radius as a fraction of the scene radius, breathing from 0.9 to 1.1 of it. */
private const val ANCHOR_RING = 0.035f
internal const val ANCHOR_RING_REST = 0.9f
internal const val ANCHOR_RING_BREATH = 0.2f
private const val ANCHOR_FILL_SPREAD = 1.6f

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
private const val FULL_CIRCLE_DEG = 360f

/** The halo layer is drawn at this fraction of the frame's width and height, then scaled back up. */
private const val HALO_LAYER_SCALE = 4f

private val COOL_TINT = Color(0.55f, 0.70f, 1.0f)

/** Draws one frame of the scene. Holds every buffer a frame needs, so a steady frame allocates nothing new. */
internal class SceneRenderer {
    private val gradient = ditheredGradient()
    private val ditherBrush by lazy { ShaderBrush(ImageShader(ditherTile(), TileMode.Repeated, TileMode.Repeated)) }
    private val backdrop = Backdrop()
    private val screen = ScreenProjector()
    private val pa = Projected()
    private val pb = Projected()
    private val haloImage = haloSprite()
    private val halos = HaloPainter(haloImage)
    private val haloFans = FanBatch()
    private val fanPaint = Paint().apply { color = Color.White }
    private val colors = SceneColors()
    private val look = OrbLook()

    // Core draw data captured during the halo pass so OrbLook.fill() runs once per orb per frame.
    private var coreX = FloatArray(0)
    private var coreY = FloatArray(0)
    private var coreR = FloatArray(0)
    private var coreColors = IntArray(0)
    private var coreCount = 0

    // This frame's light: the palette's dim for the hour, the core's gentler share of it and the saturation.
    private var dim = 1f
    private var coreDim = 1f
    private var sat = 1.0
    private var dp1 = 1f

    /**
     * Draws the frame into [scope]. [haloLayer] is where the orb halos are drawn at a fraction of the resolution:
     * they are soft enough that scaling them up shows nothing, and a TV's GPU spends most of a frame filling them.
     */
    fun draw(
        scope: DrawScope,
        engine: AmbientEngine,
        scene: SceneModel,
        palette: AmbientPalette,
        haloLayer: GraphicsLayer,
    ) {
        colors.use(palette)
        val t = engine.playbackSeconds()
        val minute = scene.minuteOfDay
        dim = palette.dim(minute).toFloat()
        coreDim = sqrt(dim)
        with(scope) {
            scene.aspect = size.width.toDouble() / size.height.coerceAtLeast(1f)
            sat = scene.saturation
            screen.begin(scene, size.width, size.height)
            val background = ScenePasses.on(ScenePasses.BACKGROUND)
            if (background) drawBackground(scene, palette, t)
            dp1 = 1.dp.toPx()
            if (background && gradient == null) drawHaze(scene, palette)
            screen.projectOrbs()
            if (ScenePasses.on(ScenePasses.EDGES)) drawEdges(scene, palette)
            if (ScenePasses.on(ScenePasses.ANCHOR)) drawAnchor(scene, palette)
            drawHalos(scene, haloLayer, ScenePasses.on(ScenePasses.HALOS))
            if (ScenePasses.on(ScenePasses.CORES)) drawCores()
            if (ScenePasses.on(ScenePasses.PULSES)) drawPulses(scene)
            if (ScenePasses.on(ScenePasses.RIPPLES)) drawRipples(scene, palette)
        }
    }

    private fun DrawScope.drawBackground(scene: SceneModel, palette: AmbientPalette, t: Double) {
        val hueDeg = timeHueOffset(scene.minuteOfDay) + scene.hueShift
        val breathe = scene.fieldBreath(t)
        val sway = scene.sway.toFloat()
        val top = shiftColor(palette.backgroundTop, hueDeg, sat, dim * breathe)
        val bottom = shiftColor(palette.backgroundBottom, hueDeg + BOTTOM_HUE_OFFSET_DEG, sat, dim * breathe)
        val start = Offset(size.width * (GRADIENT_CENTER + sway), 0f)
        val end = Offset(size.width * (GRADIENT_CENTER - sway), size.height)
        if (gradient != null) {
            backdrop.top = top
            backdrop.bottom = bottom
            backdrop.start = start
            backdrop.end = end
            backdrop.haze = if (scene.haze > MIN_HAZE) hazeColor(scene.haze, palette, sat, dim) else Color.Transparent
            backdrop.hazeCenter = Offset(screen.cx, screen.cy)
            backdrop.hazeRadius = screen.radius * HAZE_SPREAD
            backdrop.keepBlack = palette.trueBlack
            gradient.paint.shader = gradient.shader(backdrop)
            drawIntoCanvas { it.drawRect(0f, 0f, size.width, size.height, gradient.paint) }
        } else {
            drawRect(Brush.linearGradient(listOf(top, bottom), start = start, end = end))
            if (!palette.trueBlack) drawRect(ditherBrush)
        }
    }

    private fun DrawScope.drawHaze(scene: SceneModel, palette: AmbientPalette) {
        if (scene.haze > MIN_HAZE) {
            val center = Offset(screen.cx, screen.cy)
            val hazeRadius = screen.radius * HAZE_SPREAD
            val hazeColor = hazeColor(scene.haze, palette, sat, dim)
            drawCircle(
                Brush.radialGradient(listOf(hazeColor, Color.Transparent), center = center, radius = hazeRadius),
                radius = hazeRadius,
                center = center,
            )
        }
    }

    private fun DrawScope.drawEdges(scene: SceneModel, palette: AmbientPalette) {
        for (e in scene.edges) {
            if (!screen.resolve(e.a, pa) || !screen.resolve(e.b, pb)) continue
            drawLine(
                palette.edge.copy(alpha = (0.12 * scene.edgeStrength(e) * dim).toFloat()),
                Offset(pa.x.toFloat(), pa.y.toFloat()),
                Offset(pb.x.toFloat(), pb.y.toFloat()),
                strokeWidth = dp1 * ((pa.scale + pb.scale) / 2).toFloat(),
            )
        }
    }

    private fun DrawScope.drawAnchor(scene: SceneModel, palette: AmbientPalette) {
        val ring = scene.anchorBreath.toFloat()
        screen.resolve(null, pa)
        val ringCenter = Offset(pa.x.toFloat(), pa.y.toFloat())
        val breathing = ANCHOR_RING_REST + ANCHOR_RING_BREATH * ring
        val ringRadius = screen.radius * ANCHOR_RING * breathing * pa.scale.toFloat()
        val color = desaturate(scene.anchor?.let { colors.node(it.node) } ?: palette.anchor, sat)
        halos.draw(this, ringCenter, ringRadius * ANCHOR_FILL_SPREAD, color, anchorFillAlpha(ring) * coreDim)
        drawCircle(
            color.copy(alpha = anchorRingAlpha(ring) * coreDim),
            radius = ringRadius,
            center = ringCenter,
            style = Stroke(width = dp1 * pa.scale.toFloat()),
        )
    }

    /**
     * Every orb's halo, far to near, into [layer] at 1/[HALO_LAYER_SCALE] of the frame, then the layer scaled up; with
     * [visible] false only the cores are gathered, for measuring the halos' cost.
     */
    private fun DrawScope.drawHalos(scene: SceneModel, layer: GraphicsLayer, visible: Boolean) {
        val radius = screen.radius
        val inv = 1f / HALO_LAYER_SCALE
        val minCore = 1.5.dp.toPx()
        val n = screen.orbCount
        if (n > coreX.size) {
            val cap = maxOf(n, coreX.size * 2)
            coreX = FloatArray(cap)
            coreY = FloatArray(cap)
            coreR = FloatArray(cap)
            coreColors = IntArray(cap)
        }
        coreCount = 0
        layer.compositingStrategy = CompositingStrategy.Offscreen
        layer.pivotOffset = Offset.Zero
        layer.scaleX = HALO_LAYER_SCALE
        layer.scaleY = HALO_LAYER_SCALE
        val small = IntSize(
            ceil(size.width * inv).toInt().coerceAtLeast(1),
            ceil(size.height * inv).toInt().coerceAtLeast(1),
        )
        layer.record(small) {
            if (canDrawFans) haloFans.begin()
            for (idx in 0 until n) {
                val o = screen.orbAt(idx) ?: continue
                look.fill(scene, o, CloudMotion.depthT(o.projDepth), colors, sat)
                val ox = o.projX.toFloat()
                val oy = o.projY.toFloat()
                val os = o.projScale.toFloat()
                val ci = coreCount++
                coreX[ci] = ox
                coreY[ci] = oy
                coreR[ci] = maxOf(minCore, radius * look.coreGlowRadius) * look.coreScale * os
                coreColors[ci] = look.color.copy(alpha = look.coreAlpha * coreDim).toArgb()
                val x = ox * inv
                val y = oy * inv
                val r = radius * look.haloRadius * os * inv
                val alpha = (look.haloAlpha * dim * haloDetail(r)).coerceIn(0f, 1f)
                when {
                    !visible || alpha <= 0f || r <= 0f || offLayer(x, y, r, small) -> Unit
                    canDrawFans -> haloFans.add(x, y, r, look.haloColor.copy(alpha = alpha).toArgb())
                    else -> halos.draw(this, Offset(x, y), r, look.haloColor, alpha)
                }
            }
            if (canDrawFans) {
                haloFans.finish()
                drawFans(haloFans, fanPaint)
            }
        }
        if (visible) drawLayer(layer)
    }

    /** Every orb's crisp core, far to near, over all the halos. */
    private fun DrawScope.drawCores() {
        for (i in 0 until coreCount) {
            drawCircle(Color(coreColors[i]), radius = coreR[i], center = Offset(coreX[i], coreY[i]))
        }
    }

    private fun DrawScope.drawPulses(scene: SceneModel) {
        for (pu in scene.pulses) {
            if (!screen.resolve(pu.fromNode, pa) || !screen.resolve(pu.toNode, pb)) continue
            val p = scene.progress(pu).toFloat()
            val tp = (p - PULSE_TAIL).coerceAtLeast(0f)
            val head = Offset((pa.x + (pb.x - pa.x) * p).toFloat(), (pa.y + (pb.y - pa.y) * p).toFloat())
            val tail = Offset((pa.x + (pb.x - pa.x) * tp).toFloat(), (pa.y + (pb.y - pa.y) * tp).toFloat())
            val headScale = (pa.scale + (pb.scale - pa.scale) * p).toFloat()
            val color = desaturate(colors.node(pu.colorNode), sat)
            val a = (if (p >= 1f) ARRIVED_PULSE_ALPHA else PULSE_ALPHA) * dim
            drawLine(color.copy(alpha = a * 0.5f), tail, head, strokeWidth = 2.dp.toPx() * headScale)
            drawCircle(color.copy(alpha = a), radius = screen.radius * 0.012f * headScale, center = head)
        }
    }

    private fun DrawScope.drawRipples(scene: SceneModel, palette: AmbientPalette) {
        for (rp in scene.ripples) {
            val o = scene.orb(rp.node) ?: continue
            val s = o.projScale.toFloat()
            val p = scene.progress(rp).toFloat()
            val fade = (1f - p) * (1f - p) * (if (rp.echo == 0) RIPPLE_ALPHA else ECHO_RIPPLE_ALPHA) * dim
            val maxR = screen.radius * (RIPPLE_REACH + RIPPLE_REACH_PER_STRENGTH * rp.strength) * s
            val base = if (rp.kind == PacketKind.Other) palette.text else colors.shifted(rp.node, rp.hueDegrees)
            val color = cool(desaturate(base, sat), rp.coolMix)
            val width = RippleLook.rippleWidthDp(rp.kind, rp.widthTrim, p.toDouble()).toFloat() * dp1 * s
            val center = Offset(o.projX.toFloat(), o.projY.toFloat())
            val ringColor = color.copy(alpha = fade)
            if (rp.style == RingStyle.Dashed) {
                drawDashedRing(ringColor, center, maxR * p, width)
            } else {
                drawCircle(ringColor, radius = maxR * p, center = center, style = Stroke(width = width))
            }
        }
    }

    private fun DrawScope.drawDashedRing(color: Color, center: Offset, radius: Float, width: Float) {
        val sweep = FULL_CIRCLE_DEG / DASH_COUNT
        val stroke = Stroke(width = width)
        val topLeft = Offset(center.x - radius, center.y - radius)
        val box = Size(radius * 2, radius * 2)
        for (d in 0 until DASH_COUNT) {
            drawArc(
                color,
                startAngle = d * sweep,
                sweepAngle = sweep / 2,
                useCenter = false,
                topLeft = topLeft,
                size = box,
                style = stroke,
            )
        }
    }
}

/** The haze's color at its centre: [haze] of the palette's haze at [HAZE_ALPHA], desaturated and dimmed. */
private fun hazeColor(haze: Double, palette: AmbientPalette, sat: Double, dim: Float): Color =
    desaturate(palette.haze, sat).copy(alpha = (haze * HAZE_ALPHA * dim).toFloat())

/** The dither tile's pixels as ARGB: half white and half black at a faint alpha, so the gradient does not band. */
internal fun ditherPixels(): IntArray {
    val rng = Rng(DITHER_SEED)
    val alpha = DITHER_ALPHA_CODE shl ALPHA_SHIFT
    return IntArray(DITHER_SIZE * DITHER_SIZE) {
        val white = rng.nextDouble() < WHITE_SHARE
        alpha or if (white) WHITE_RGB else 0
    }
}

/**
 * The dither tile; laid over the gradient so projectors and LCDs do not band. A [AmbientPalette.trueBlack] look
 * draws none: any white dither lights a black pixel, and black dither cannot move one so dark.
 */
private fun ditherTile(): ImageBitmap {
    val bmp = ImageBitmap(DITHER_SIZE, DITHER_SIZE)
    val canvas = Canvas(bmp)
    val paint = Paint()
    ditherPixels().forEachIndexed { i, argb ->
        val x = i % DITHER_SIZE
        val y = i / DITHER_SIZE
        paint.color = Color(argb)
        canvas.drawRect(Rect(x.toFloat(), y.toFloat(), x + 1f, y + 1f), paint)
    }
    return readyToDraw(bmp)
}

/**
 * How much of a halo [radius] layer pixels wide to draw: all of it from [HALO_FULL_DETAIL_PX], fading to none at
 * [HALO_MIN_DETAIL_PX], where it would cover less than a pixel of the quarter-size layer and cost a draw for nothing.
 */
internal fun haloDetail(radius: Float): Float =
    ((radius - HALO_MIN_DETAIL_PX) / (HALO_FULL_DETAIL_PX - HALO_MIN_DETAIL_PX)).coerceIn(0f, 1f)

/** Whether a disc of [r] around [x], [y] misses a layer of [size] entirely. */
private fun offLayer(x: Float, y: Float, r: Float, size: IntSize): Boolean =
    x + r < 0f || y + r < 0f || x - r > size.width || y - r > size.height

private const val HALO_MIN_DETAIL_PX = 0.5f
private const val HALO_FULL_DETAIL_PX = 1f

/** [c] pulled toward a cool blue by [mix] 0..1. */
internal fun cool(c: Color, mix: Float): Color =
    if (mix <= 0f) {
        c
    } else {
        Color(
            c.red + (COOL_TINT.red - c.red) * mix,
            c.green + (COOL_TINT.green - c.green) * mix,
            c.blue + (COOL_TINT.blue - c.blue) * mix,
            c.alpha,
        )
    }
