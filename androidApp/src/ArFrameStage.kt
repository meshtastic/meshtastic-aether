package org.meshtastic.aether

import org.meshtastic.aether.visual.SpatialFrame
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** GL frames kept between two UI frames for the node budget: a 120 Hz surface draws two or three. */
internal const val DRAWN_CAPACITY = 16

/** A copy of one [SpatialFrame]'s arrays and counts, grown only when a frame outgrows it. */
internal class StagedFrame {
    var sprites = FloatArray(0)
        private set
    var lines = FloatArray(0)
        private set
    var rings = FloatArray(0)
        private set
    var spriteCount = 0
        private set
    var lineCount = 0
        private set
    var ringCount = 0
        private set

    fun copyFrom(frame: SpatialFrame) {
        val spriteFloats = frame.spriteCount * SpatialFrame.SPRITE_STRIDE
        val lineFloats = frame.lineVertexCount * SpatialFrame.LINE_STRIDE
        val ringFloats = frame.ringCount * SpatialFrame.RING_STRIDE
        if (sprites.size < spriteFloats) sprites = FloatArray(frame.sprites.size)
        if (lines.size < lineFloats) lines = FloatArray(frame.lines.size)
        if (rings.size < ringFloats) rings = FloatArray(frame.rings.size)
        System.arraycopy(frame.sprites, 0, sprites, 0, spriteFloats)
        System.arraycopy(frame.lines, 0, lines, 0, lineFloats)
        System.arraycopy(frame.rings, 0, rings, 0, ringFloats)
        spriteCount = frame.spriteCount
        lineCount = frame.lineVertexCount
        ringCount = frame.ringCount
    }
}

/** The GL thread's copy of the cloud: direct buffers and the element counts of the frame they hold. */
internal class ArCloud {
    var spriteData: FloatBuffer = directFloats(0)
        private set
    var lineData: FloatBuffer = directFloats(0)
        private set
    var ringData: FloatBuffer = directFloats(0)
        private set
    var spriteCount = 0
        private set
    var lineCount = 0
        private set
    var ringCount = 0
        private set

    fun clear() {
        spriteCount = 0
        lineCount = 0
        ringCount = 0
    }

    fun load(staged: StagedFrame) {
        spriteCount = staged.spriteCount
        lineCount = staged.lineCount
        ringCount = staged.ringCount
        spriteData = fill(spriteData, staged.sprites, spriteCount * SpatialFrame.SPRITE_STRIDE)
        lineData = fill(lineData, staged.lines, lineCount * SpatialFrame.LINE_STRIDE)
        ringData = fill(ringData, staged.rings, ringCount * SpatialFrame.RING_STRIDE)
    }

    /** Writes the first [count] of [from] into [into], or into a bigger buffer when it is too small. */
    private fun fill(into: FloatBuffer, from: FloatArray, count: Int): FloatBuffer {
        val out = if (into.capacity() < count) directFloats(from.size) else into
        out.clear()
        out.put(from, 0, count)
        out.flip()
        return out
    }
}

internal fun directFloats(count: Int): FloatBuffer =
    ByteBuffer.allocateDirect(count * Float.SIZE_BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer()

/**
 * The hand-off between the UI thread, which advances the scene, and the GL thread, which draws it, under one lock; also
 * the times of the frames the GL thread drew.
 */
internal class ArFrameStage {
    private val lock = Any()
    private val frame = StagedFrame()
    private var staged = 0L
    private var uploaded = -1L
    private val drawn = LongArray(DRAWN_CAPACITY)
    private var drawnCount = 0

    /** Copies this frame's arrays for the GL thread. */
    fun stage(frame: SpatialFrame) {
        synchronized(lock) {
            this.frame.copyFrom(frame)
            staged++
        }
    }

    /** Forgets what the GL thread holds, as a new GL context needs the staged frame again. */
    fun invalidate() {
        synchronized(lock) { uploaded = -1L }
    }

    /**
     * Loads the staged frame into [into], unless the GL thread already has it: it can draw more often than the scene
     * advances.
     */
    fun takeNew(into: ArCloud): Boolean = synchronized(lock) {
        if (staged == uploaded) return false
        uploaded = staged
        into.load(frame)
        true
    }

    /** Notes that the GL thread drew a frame now. */
    fun recordDrawn() {
        synchronized(lock) { if (drawnCount < DRAWN_CAPACITY) drawn[drawnCount++] = System.nanoTime() }
    }

    /** Copies the times of the frames drawn since the last call into [into], oldest first, and returns how many. */
    fun takeDrawn(into: LongArray): Int = synchronized(lock) {
        val n = minOf(drawnCount, into.size)
        System.arraycopy(drawn, 0, into, 0, n)
        drawnCount = 0
        n
    }
}
