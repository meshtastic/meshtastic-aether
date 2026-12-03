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
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.readyToDraw
import org.meshtastic.aether.theme.SceneLight
import org.meshtastic.aether.ui.AmbientEngine
import kotlin.math.ceil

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

/** The background gradient sways around the centre. */
private const val GRADIENT_CENTER = 0.5f

private const val FULL_CIRCLE_DEG = 360f

/** The low-resolution soft sprites are drawn at this fraction of the frame's width and height, then scaled back up. */
private const val HALO_LAYER_SCALE = 4f

private const val SPRITE = DisplayList.SPRITE_STRIDE
private const val LINE = DisplayList.LINE_STRIDE
private const val RING = DisplayList.RING_STRIDE

/**
 * Draws one frame of the flat scene: the scene's visual fills a [DisplayList] in pixels through its [FlatView], the
 * same list the spatial views draw in metres, and this draws it on a Compose canvas. Holds every buffer a frame needs,
 * so a steady frame allocates nothing new.
 */
internal class SceneRenderer {
    private val gradient = ditheredGradient()
    private val ditherBrush by lazy { ShaderBrush(ImageShader(ditherTile(), TileMode.Repeated, TileMode.Repeated)) }
    private val backdrop = Backdrop()
    private val flat = FlatScene()
    private val list = DisplayList()
    private val group = Group()
    private val haloImage = haloSprite()
    private val halos = HaloPainter(haloImage)
    private val haloFans = FanBatch()
    private val mesh = MeshBatch()
    private val fanPaint = Paint().apply { color = Color.White }
    private var cachedStrokeWidth = Float.NaN
    private var cachedStroke = Stroke(0f)

    private fun strokeFor(width: Float): Stroke {
        if (width != cachedStrokeWidth) {
            cachedStrokeWidth = width
            cachedStroke = Stroke(width)
        }
        return cachedStroke
    }

    /**
     * Draws the frame into [scope]. [haloLayers] are where the orb halos are drawn at a fraction of the resolution:
     * they are soft enough that scaling them up shows nothing, and a TV's GPU spends most of a frame filling them.
     * Each low-resolution group needs a layer of its own, since a layer recorded twice in a frame shows only its last
     * recording: one for the visual drawn and one for the visual leaving during a switch.
     */
    fun draw(
        scope: DrawScope,
        engine: AmbientEngine,
        scene: SceneModel,
        light: SceneLight,
        haloLayers: List<GraphicsLayer>,
    ) {
        with(scope) {
            scene.aspect = size.width.toDouble() / size.height.coerceAtLeast(1f)
            flat.emit(scene, light, engine.playbackSeconds(), size.width, size.height, 1.dp.toPx(), list)
            if (ScenePasses.on(ScenePasses.BACKGROUND)) drawBackdrop()
            var lowRes = 0
            for (g in 0 until list.groupCount) {
                if (drawGroup(g, haloLayers[minOf(lowRes, haloLayers.lastIndex)])) lowRes++
            }
        }
    }

    private fun DrawScope.drawBackdrop() {
        val sway = list.sway
        val start = Offset(size.width * (GRADIENT_CENTER + sway), 0f)
        val end = Offset(size.width * (GRADIENT_CENTER - sway), size.height)
        val center = Offset(list.hazeX, list.hazeY)
        val hazeRadius = list.hazeRadius
        if (gradient != null) {
            backdrop.top = Color(list.top)
            backdrop.bottom = Color(list.bottom)
            backdrop.start = start
            backdrop.end = end
            backdrop.haze = Color(list.haze)
            backdrop.hazeCenter = center
            backdrop.hazeRadius = hazeRadius
            backdrop.keepBlack = list.keepBlack
            gradient.paint.shader = gradient.shader(backdrop)
            drawIntoCanvas { it.drawRect(0f, 0f, size.width, size.height, gradient.paint) }
        } else {
            drawRect(Brush.linearGradient(listOf(Color(list.top), Color(list.bottom)), start = start, end = end))
            if (!list.keepBlack) drawRect(ditherBrush)
            if (list.haze != 0) {
                val haze = listOf(Color(list.haze), Color.Transparent)
                drawCircle(
                    Brush.radialGradient(haze, center = center, radius = hazeRadius),
                    radius = hazeRadius,
                    center = center,
                )
            }
        }
    }

    /** One group: its lines, its soft sprites, its crisp sprites, then its rings; true when it recorded [haloLayer]. */
    private fun DrawScope.drawGroup(g: Int, haloLayer: GraphicsLayer): Boolean {
        val gr = group.also { list.group(g, it) }
        val on = ScenePasses.on(gr.pass)
        if (on) drawLines(gr.segmentStart, gr.segmentEnd)
        val soft = ScenePasses.on(gr.softPass) && hasSoftSprites(list.sprites, gr.spriteStart, gr.spriteEnd)
        val recorded = soft && gr.lowResSoft
        if (recorded) {
            drawSoftLowRes(gr.spriteStart, gr.spriteEnd, haloLayer)
        } else if (soft) {
            drawSoft(gr.spriteStart, gr.spriteEnd)
        }
        if (on) {
            drawCrisp(gr.spriteStart, gr.spriteEnd)
            drawRings(gr.ringStart, gr.ringEnd)
        }
        return recorded
    }

    private fun DrawScope.drawLines(from: Int, to: Int) {
        if (from >= to) return
        val l = list.lines
        if (canDrawFans) {
            mesh.begin()
            for (seg in from until to) {
                val i = seg * 2 * LINE
                val j = i + LINE
                mesh.addLine(
                    l[i],
                    l[i + 1],
                    l[j],
                    l[j + 1],
                    list.lineWidths[seg],
                    packedArgb(l, i + SpatialFrame.LINE_RED, l[i + SpatialFrame.LINE_ALPHA]),
                )
            }
            mesh.finish()
            drawMesh(mesh, fanPaint)
            return
        }
        for (seg in from until to) {
            val i = seg * 2 * LINE
            val j = i + LINE
            drawLine(
                rgba(l, i + SpatialFrame.LINE_RED, l[i + SpatialFrame.LINE_ALPHA]),
                Offset(l[i], l[i + 1]),
                Offset(l[j], l[j + 1]),
                strokeWidth = list.lineWidths[seg],
            )
        }
    }

    private fun DrawScope.drawSoft(from: Int, to: Int) {
        val s = list.sprites
        for (k in from until to) {
            val i = k * SPRITE
            if (s[i + SpatialFrame.SPRITE_CRISP] != 0f) continue
            val color = rgba(s, i + SpatialFrame.SPRITE_RED, 1f)
            val radius = s[i + SpatialFrame.SPRITE_RADIUS]
            halos.draw(this, Offset(s[i], s[i + 1]), radius, color, s[i + SpatialFrame.SPRITE_ALPHA])
        }
    }

    /** The soft sprites into [layer] at 1/[HALO_LAYER_SCALE] of the frame, then the layer scaled up. */
    private fun DrawScope.drawSoftLowRes(from: Int, to: Int, layer: GraphicsLayer) {
        val inv = 1f / HALO_LAYER_SCALE
        layer.compositingStrategy = CompositingStrategy.Offscreen
        layer.pivotOffset = Offset.Zero
        layer.scaleX = HALO_LAYER_SCALE
        layer.scaleY = HALO_LAYER_SCALE
        val small = IntSize(
            ceil(size.width * inv).toInt().coerceAtLeast(1),
            ceil(size.height * inv).toInt().coerceAtLeast(1),
        )
        val s = list.sprites
        layer.record(small) {
            if (canDrawFans) haloFans.begin()
            for (k in from until to) {
                val i = k * SPRITE
                if (s[i + SpatialFrame.SPRITE_CRISP] != 0f) continue
                val x = s[i] * inv
                val y = s[i + 1] * inv
                val r = s[i + SpatialFrame.SPRITE_RADIUS] * inv
                val alpha = (s[i + SpatialFrame.SPRITE_ALPHA] * haloDetail(r)).coerceIn(0f, 1f)
                when {
                    alpha <= 0f || r <= 0f || offLayer(x, y, r, small) -> Unit
                    canDrawFans -> haloFans.add(x, y, r, packedArgb(s, i + SpatialFrame.SPRITE_RED, alpha))
                    else -> halos.draw(this, Offset(x, y), r, rgba(s, i + SpatialFrame.SPRITE_RED, 1f), alpha)
                }
            }
            if (canDrawFans) {
                haloFans.finish()
                drawFans(haloFans, fanPaint)
            }
        }
        drawLayer(layer)
    }

    private fun DrawScope.drawCrisp(from: Int, to: Int) {
        if (from >= to) return
        val s = list.sprites
        if (canDrawFans) {
            mesh.begin()
            for (k in from until to) {
                val i = k * SPRITE
                if (s[i + SpatialFrame.SPRITE_CRISP] == 0f) continue
                mesh.addDisc(
                    s[i],
                    s[i + 1],
                    s[i + SpatialFrame.SPRITE_RADIUS],
                    packedArgb(s, i + SpatialFrame.SPRITE_RED, s[i + SpatialFrame.SPRITE_ALPHA]),
                )
            }
            mesh.finish()
            drawMesh(mesh, fanPaint)
            return
        }
        for (k in from until to) {
            val i = k * SPRITE
            if (s[i + SpatialFrame.SPRITE_CRISP] == 0f) continue
            drawCircle(
                rgba(s, i + SpatialFrame.SPRITE_RED, s[i + SpatialFrame.SPRITE_ALPHA]),
                radius = s[i + SpatialFrame.SPRITE_RADIUS],
                center = Offset(s[i], s[i + 1]),
            )
        }
    }

    private fun DrawScope.drawRings(from: Int, to: Int) {
        if (from >= to) return
        val r = list.rings
        if (canDrawFans) {
            // Solid rings batch into one mesh per run; a dashed ring flushes the run first, so list order holds.
            fun flushRings() {
                mesh.finish()
                drawMesh(mesh, fanPaint)
                mesh.begin()
            }
            mesh.begin()
            for (k in from until to) {
                val i = k * RING
                val dashes = r[i + SpatialFrame.RING_DASHES]
                if (dashes <= 0f) {
                    mesh.addRing(
                        r[i],
                        r[i + 1],
                        r[i + SpatialFrame.RING_RADIUS],
                        r[i + SpatialFrame.RING_WIDTH],
                        packedArgb(r, i + SpatialFrame.RING_RED, r[i + SpatialFrame.RING_ALPHA]),
                    )
                    continue
                }
                flushRings()
                drawDashedRing(
                    rgba(r, i + SpatialFrame.RING_RED, r[i + SpatialFrame.RING_ALPHA]),
                    Offset(r[i], r[i + 1]),
                    r[i + SpatialFrame.RING_RADIUS],
                    r[i + SpatialFrame.RING_WIDTH],
                    dashes.toInt(),
                )
            }
            flushRings()
            return
        }
        for (k in from until to) {
            val i = k * RING
            val color = rgba(r, i + SpatialFrame.RING_RED, r[i + SpatialFrame.RING_ALPHA])
            val center = Offset(r[i], r[i + 1])
            val radius = r[i + SpatialFrame.RING_RADIUS]
            val width = r[i + SpatialFrame.RING_WIDTH]
            if (r[i + SpatialFrame.RING_DASHES] > 0f) {
                drawDashedRing(color, center, radius, width, r[i + SpatialFrame.RING_DASHES].toInt())
            } else {
                drawCircle(color, radius = radius, center = center, style = strokeFor(width))
            }
        }
    }

    private fun DrawScope.drawDashedRing(color: Color, center: Offset, radius: Float, width: Float, dashes: Int) {
        val sweep = FULL_CIRCLE_DEG / dashes
        val stroke = strokeFor(width)
        val topLeft = Offset(center.x - radius, center.y - radius)
        val box = Size(radius * 2, radius * 2)
        for (d in 0 until dashes) {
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

/** Whether [sprites] holds at least one soft sprite in [from] until [to]. */
private fun hasSoftSprites(sprites: FloatArray, from: Int, to: Int): Boolean {
    for (k in from until to) {
        if (sprites[k * SPRITE + SpatialFrame.SPRITE_CRISP] == 0f) return true
    }
    return false
}

/** The color whose red, green and blue start at [at] in [a], at [alpha]. */
private fun rgba(a: FloatArray, at: Int, alpha: Float): Color =
    Color(a[at], a[at + 1], a[at + 2], alpha.coerceIn(0f, 1f))

/** Packed ARGB for the color whose red, green and blue start at [at] in [a], at [alpha]. */
private fun packedArgb(a: FloatArray, at: Int, alpha: Float): Int =
    DisplayList.argb(a[at], a[at + 1], a[at + 2], alpha)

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
 * The dither tile; laid over the gradient so projectors and LCDs do not band. A [SceneLight.keepBlack] level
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
