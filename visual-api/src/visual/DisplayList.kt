package org.meshtastic.aether.visual

/**
 * One frame of the scene as primitives every view draws: soft and crisp sprites, line segments and rings, in groups,
 * behind a [backdrop]-style gradient. The flat scene draws it in pixels and the headset, AR and browser views draw it
 * in meters; what fills it neither knows nor cares which. The arrays are the ones a spatial view uploads as they are,
 * with the strides below, and are reused: they grow only when the mesh does. Colors are packed ARGB; a primitive's
 * opacity is its own float, apart from the color's eight-bit alpha.
 *
 * A group is drawn in one order whatever filled it: its lines, its soft sprites, its crisp sprites, then its rings.
 * Each group names the [ScenePasses] pass that meters it, and its soft sprites may take a pass of their own and be
 * drawn at a fraction of the resolution, which one group a frame asks for, or one per visual during a switch.
 */
class DisplayList {
    var sprites = FloatArray(SPRITE_STRIDE * INITIAL_SPRITES)
        private set
    var spriteCount = 0
        private set

    var lines = FloatArray(LINE_STRIDE * INITIAL_LINE_VERTICES)
        private set
    var lineVertexCount = 0
        private set

    /** One stroke width per segment, in the space's units; a view that draws lines at a fixed width ignores it. */
    var lineWidths = FloatArray(INITIAL_LINE_VERTICES / 2)
        private set

    var rings = FloatArray(RING_STRIDE * INITIAL_RINGS)
        private set
    var ringCount = 0
        private set

    /** The field's gradient, top to bottom as opaque ARGB, swaying [sway] of the width either side of the centre. */
    var top = BLACK
    var bottom = BLACK
    var sway = 0f

    /** The haze over the field's centre as ARGB with its opacity, 0 for none. */
    var haze = 0

    /** Where a flat view centres the haze and how far it reaches, in the view's units; a spatial view ignores them. */
    var hazeX = 0f
    var hazeY = 0f
    var hazeRadius = 0f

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
        top = BLACK
        bottom = BLACK
        sway = 0f
        haze = 0
        hazeX = 0f
        hazeY = 0f
        hazeRadius = 0f
        keepBlack = false
    }

    fun sprite(at: Placed, radius: Float, argb: Int, alpha: Float, crisp: Boolean) =
        sprite(at.x.toFloat(), at.y.toFloat(), at.z.toFloat(), radius, argb, alpha, crisp)

    @Suppress("LongParameterList")
    fun sprite(x: Float, y: Float, z: Float, radius: Float, argb: Int, alpha: Float, crisp: Boolean) {
        var i = spriteCount * SPRITE_STRIDE
        if (i + SPRITE_STRIDE > sprites.size) sprites = sprites.copyOf(sprites.size * 2)
        val s = sprites
        s[i++] = x
        s[i++] = y
        s[i++] = z
        s[i++] = radius
        s[i++] = red(argb)
        s[i++] = green(argb)
        s[i++] = blue(argb)
        s[i++] = alpha
        s[i] = if (crisp) 1f else 0f
        spriteCount++
    }

    fun line(from: Placed, to: Placed, argb: Int, alpha: Float, width: Float) = line(
        from.x.toFloat(), from.y.toFloat(), from.z.toFloat(),
        to.x.toFloat(), to.y.toFloat(), to.z.toFloat(),
        argb, alpha, width,
    )

    @Suppress("LongParameterList")
    fun line(
        ax: Float,
        ay: Float,
        az: Float,
        bx: Float,
        by: Float,
        bz: Float,
        argb: Int,
        alpha: Float,
        width: Float,
    ) {
        val stride = LINE_STRIDE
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
            l[i++] = red(argb)
            l[i++] = green(argb)
            l[i++] = blue(argb)
            l[i++] = alpha
        }
        lineVertexCount += 2
    }

    /** A ring around [at] at [alpha]. */
    @Suppress("LongParameterList")
    fun ring(at: Placed, radius: Float, width: Float, argb: Int, alpha: Float, dashes: Int) {
        var i = ringCount * RING_STRIDE
        if (i + RING_STRIDE > rings.size) rings = rings.copyOf(rings.size * 2)
        val r = rings
        r[i++] = at.x.toFloat()
        r[i++] = at.y.toFloat()
        r[i++] = at.z.toFloat()
        r[i++] = radius
        r[i++] = width
        r[i++] = red(argb)
        r[i++] = green(argb)
        r[i++] = blue(argb)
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

    /**
     * Mid-way through a switch of visual: blends the backdrop from [from]'s toward this list's by [progress] 0..1, then
     * adds [from]'s primitives and groups after this list's own, so a view draws both visuals' nodes in one pass.
     */
    fun fadeFrom(from: DisplayList, progress: Float) {
        val t = progress.coerceIn(0f, 1f)
        top = mix(from.top, top, t)
        bottom = mix(from.bottom, bottom, t)
        haze = mix(from.haze, haze, t)
        when {
            from.hazeRadius == 0f -> Unit
            hazeRadius == 0f -> {
                hazeX = from.hazeX
                hazeY = from.hazeY
                hazeRadius = from.hazeRadius
            }
            else -> {
                hazeX = from.hazeX + (hazeX - from.hazeX) * t
                hazeY = from.hazeY + (hazeY - from.hazeY) * t
                hazeRadius = from.hazeRadius + (hazeRadius - from.hazeRadius) * t
            }
        }
        sway = from.sway + (sway - from.sway) * t
        keepBlack = keepBlack && from.keepBlack
        val sprite0 = spriteCount
        val segment0 = lineVertexCount / 2
        val ring0 = ringCount
        while (sprites.size < (spriteCount + from.spriteCount) * SPRITE_STRIDE) {
            sprites = sprites.copyOf(sprites.size * 2)
        }
        from.sprites.copyInto(sprites, spriteCount * SPRITE_STRIDE, 0, from.spriteCount * SPRITE_STRIDE)
        spriteCount += from.spriteCount
        while (lines.size < (lineVertexCount + from.lineVertexCount) * LINE_STRIDE) {
            lines = lines.copyOf(lines.size * 2)
        }
        from.lines.copyInto(lines, lineVertexCount * LINE_STRIDE, 0, from.lineVertexCount * LINE_STRIDE)
        val segments = from.lineVertexCount / 2
        while (lineWidths.size < segment0 + segments) lineWidths = lineWidths.copyOf(lineWidths.size * 2)
        from.lineWidths.copyInto(lineWidths, segment0, 0, segments)
        lineVertexCount += from.lineVertexCount
        while (rings.size < (ringCount + from.ringCount) * RING_STRIDE) rings = rings.copyOf(rings.size * 2)
        from.rings.copyInto(rings, ringCount * RING_STRIDE, 0, from.ringCount * RING_STRIDE)
        ringCount += from.ringCount
        while (groups.size < (groupCount + from.groupCount) * GROUP_STRIDE) groups = groups.copyOf(groups.size * 2)
        for (g in 0 until from.groupCount) {
            val src = g * GROUP_STRIDE
            val dst = (groupCount + g) * GROUP_STRIDE
            groups[dst] = from.groups[src] + sprite0
            groups[dst + 1] = from.groups[src + 1] + segment0
            groups[dst + 2] = from.groups[src + 2] + ring0
            groups[dst + PASS] = from.groups[src + PASS]
            groups[dst + SOFT_PASS] = from.groups[src + SOFT_PASS]
            groups[dst + LOW_RES] = from.groups[src + LOW_RES]
        }
        groupCount += from.groupCount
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

    companion object {
        /**
         * Floats per sprite: x, y, z, radius, r, g, b, a, then 1 for a crisp disc or 0 for a soft one fading to its
         * rim.
         */
        const val SPRITE_STRIDE = 9

        /** Floats per line vertex, two per segment: x, y, z, r, g, b, a. */
        const val LINE_STRIDE = 7

        /**
         * Floats per ring: x, y, z of the centre, radius, stroke width, r, g, b, a, then 0 for a solid ring or the
         * number of dashes, each half its arc with a gap after it.
         */
        const val RING_STRIDE = 10

        const val BLACK = 0xFF000000.toInt()

        fun red(argb: Int): Float = ((argb shr RED_SHIFT) and BYTE) / BYTE_MAX
        fun green(argb: Int): Float = ((argb shr GREEN_SHIFT) and BYTE) / BYTE_MAX
        fun blue(argb: Int): Float = (argb and BYTE) / BYTE_MAX
        fun alpha(argb: Int): Float = ((argb ushr ALPHA_SHIFT) and BYTE) / BYTE_MAX

        /** Packs channels 0..1 into ARGB, each clamped and rounded to the nearest of its 256 steps. */
        fun argb(red: Float, green: Float, blue: Float, alpha: Float = 1f): Int =
            (channel(alpha) shl ALPHA_SHIFT) or (channel(red) shl RED_SHIFT) or (channel(green) shl GREEN_SHIFT) or
                channel(blue)

        /** [a] toward [b] by [t] 0..1, channel by channel, alpha too. */
        fun mix(a: Int, b: Int, t: Float): Int = if (a == b) {
            a
        } else {
            argb(
                red(a) + (red(b) - red(a)) * t,
                green(a) + (green(b) - green(a)) * t,
                blue(a) + (blue(b) - blue(a)) * t,
                alpha(a) + (alpha(b) - alpha(a)) * t,
            )
        }

        private fun channel(v: Float): Int = (v.coerceIn(0f, 1f) * BYTE_MAX + HALF).toInt()

        private const val BYTE = 0xFF
        private const val BYTE_MAX = 255f
        private const val HALF = 0.5f
        private const val RED_SHIFT = 16
        private const val GREEN_SHIFT = 8
        private const val ALPHA_SHIFT = 24
        private const val GROUP_STRIDE = 6
        private const val PASS = 3
        private const val SOFT_PASS = 4
        private const val LOW_RES = 5
        private const val INITIAL_GROUPS = 8
        private const val INITIAL_RINGS = 64
        private const val INITIAL_SPRITES = 256
        private const val INITIAL_LINE_VERTICES = 512
    }
}

/** Where a point of the scene lands in a view, and how much nearness scales what is drawn there. */
class Placed {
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
class Group {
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
