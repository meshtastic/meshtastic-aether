package org.meshtastic.aether.visual

import androidx.compose.ui.graphics.Color

/**
 * One frame of the scene as primitives every view draws: soft and crisp sprites, line segments and rings, in groups,
 * behind a [backdrop]-style gradient. The flat scene draws it in pixels and the headset, AR and browser views draw it
 * in metres; what fills it neither knows nor cares which ([ViewSpace] places it). The arrays are the ones
 * [SpatialFrame] publishes, with the same strides, and are reused: they grow only when the mesh does.
 *
 * A group is drawn in one order whatever filled it: its lines, its soft sprites, its crisp sprites, then its rings.
 * Each group names the [ScenePasses] pass that meters it, and its soft sprites may take a pass of their own and be
 * drawn at a fraction of the resolution, which only one group a frame may ask for.
 */
internal class DisplayList {
    var sprites = FloatArray(SpatialFrame.SPRITE_STRIDE * INITIAL_SPRITES)
        private set
    var spriteCount = 0
        private set

    var lines = FloatArray(SpatialFrame.LINE_STRIDE * INITIAL_LINE_VERTICES)
        private set
    var lineVertexCount = 0
        private set

    /** One stroke width per segment, in the space's units; a view that draws lines at a fixed width ignores it. */
    var lineWidths = FloatArray(INITIAL_LINE_VERTICES / 2)
        private set

    var rings = FloatArray(SpatialFrame.RING_STRIDE * INITIAL_RINGS)
        private set
    var ringCount = 0
        private set

    /** The field's gradient, top to bottom, swaying [sway] of the width either side of the centre. */
    var top = Color.Black
    var bottom = Color.Black
    var sway = 0f

    /** The haze over the field's centre, transparent for none. */
    var haze = Color.Transparent

    /** Black is kept black: nothing may lift it, not even dither. */
    var keepBlack = false

    private var groups = IntArray(GROUP_STRIDE * INITIAL_GROUPS)
    var groupCount = 0
        private set

    fun clear() {
        spriteCount = 0
        lineVertexCount = 0
        ringCount = 0
        groupCount = 0
        haze = Color.Transparent
    }

    fun sprite(at: Placed, radius: Float, color: Color, alpha: Float, crisp: Boolean) =
        sprite(at.x.toFloat(), at.y.toFloat(), at.z.toFloat(), radius, color, alpha, crisp)

    @Suppress("LongParameterList")
    fun sprite(x: Float, y: Float, z: Float, radius: Float, color: Color, alpha: Float, crisp: Boolean) {
        var i = spriteCount * SpatialFrame.SPRITE_STRIDE
        if (i + SpatialFrame.SPRITE_STRIDE > sprites.size) sprites = sprites.copyOf(sprites.size * 2)
        val s = sprites
        s[i++] = x
        s[i++] = y
        s[i++] = z
        s[i++] = radius
        s[i++] = color.red
        s[i++] = color.green
        s[i++] = color.blue
        s[i++] = alpha
        s[i] = if (crisp) 1f else 0f
        spriteCount++
    }

    fun line(from: Placed, to: Placed, color: Color, alpha: Float, width: Float) = line(
        from.x.toFloat(), from.y.toFloat(), from.z.toFloat(),
        to.x.toFloat(), to.y.toFloat(), to.z.toFloat(),
        color, alpha, width,
    )

    @Suppress("LongParameterList")
    fun line(
        ax: Float,
        ay: Float,
        az: Float,
        bx: Float,
        by: Float,
        bz: Float,
        color: Color,
        alpha: Float,
        width: Float,
    ) {
        val stride = SpatialFrame.LINE_STRIDE
        if (lineVertexCount * stride + 2 * stride > lines.size) lines = lines.copyOf(lines.size * 2)
        val segment = lineVertexCount / 2
        if (segment >= lineWidths.size) lineWidths = lineWidths.copyOf(lineWidths.size * 2)
        lineWidths[segment] = width
        val l = lines
        var i = lineVertexCount * stride
        for (end in 0 until 2) {
            l[i++] = if (end == 0) ax else bx
            l[i++] = if (end == 0) ay else by
            l[i++] = if (end == 0) az else bz
            l[i++] = color.red
            l[i++] = color.green
            l[i++] = color.blue
            l[i++] = alpha
        }
        lineVertexCount += 2
    }

    /** A ring around [at]; [alpha] stays a float apart from [color], whose alpha is only eight bits. */
    @Suppress("LongParameterList")
    fun ring(at: Placed, radius: Float, width: Float, color: Color, alpha: Float, dashes: Int) {
        var i = ringCount * SpatialFrame.RING_STRIDE
        if (i + SpatialFrame.RING_STRIDE > rings.size) rings = rings.copyOf(rings.size * 2)
        val r = rings
        r[i++] = at.x.toFloat()
        r[i++] = at.y.toFloat()
        r[i++] = at.z.toFloat()
        r[i++] = radius
        r[i++] = width
        r[i++] = color.red
        r[i++] = color.green
        r[i++] = color.blue
        r[i++] = alpha
        r[i] = dashes.toFloat()
        ringCount++
    }

    /**
     * Closes the group of everything added since the last one. [pass] meters it; [softPass] meters its soft sprites,
     * which [lowResSoft] draws at a fraction of the resolution where a view can.
     */
    fun endGroup(pass: Int, softPass: Int = pass, lowResSoft: Boolean = false) {
        var i = groupCount * GROUP_STRIDE
        if (i + GROUP_STRIDE > groups.size) groups = groups.copyOf(groups.size * 2)
        groups[i++] = spriteCount
        groups[i++] = lineVertexCount / 2
        groups[i++] = ringCount
        groups[i++] = pass
        groups[i++] = softPass
        groups[i] = if (lowResSoft) 1 else 0
        groupCount++
    }

    /** Fills [out] with the ranges and passes of group [index]. */
    fun group(index: Int, out: Group) {
        val i = index * GROUP_STRIDE
        val prev = i - GROUP_STRIDE
        out.spriteStart = if (index == 0) 0 else groups[prev]
        out.segmentStart = if (index == 0) 0 else groups[prev + 1]
        out.ringStart = if (index == 0) 0 else groups[prev + 2]
        out.spriteEnd = groups[i]
        out.segmentEnd = groups[i + 1]
        out.ringEnd = groups[i + 2]
        out.pass = groups[i + PASS]
        out.softPass = groups[i + SOFT_PASS]
        out.lowResSoft = groups[i + LOW_RES] != 0
    }

    private companion object {
        const val GROUP_STRIDE = 6
        const val PASS = 3
        const val SOFT_PASS = 4
        const val LOW_RES = 5
        const val INITIAL_GROUPS = 8
        const val INITIAL_RINGS = 64
        const val INITIAL_SPRITES = 256
        const val INITIAL_LINE_VERTICES = 512
    }
}

/** Where a point of the scene lands in a view, and how much nearness scales what is drawn there. */
internal class Placed {
    var x = 0.0
    var y = 0.0
    var z = 0.0
    var scale = 1.0

    /** Sets this to the point [t] of the way from [a] to [b]. */
    fun lerp(a: Placed, b: Placed, t: Double) {
        x = a.x + (b.x - a.x) * t
        y = a.y + (b.y - a.y) * t
        z = a.z + (b.z - a.z) * t
        scale = a.scale + (b.scale - a.scale) * t
    }
}

/** One group of a [DisplayList]: the sprites, segments and rings from each start to before each end, and its passes. */
internal class Group {
    var spriteStart = 0
    var spriteEnd = 0
    var segmentStart = 0
    var segmentEnd = 0
    var ringStart = 0
    var ringEnd = 0
    var pass = 0
    var softPass = 0
    var lowResSoft = false
}
