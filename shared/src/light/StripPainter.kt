package org.meshtastic.aether.light

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.visual.Orb
import org.meshtastic.aether.visual.Rgb
import org.meshtastic.aether.visual.SceneModel
import org.meshtastic.aether.visual.nodeRgb
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp

private const val CHANNELS = 3
private const val CHANNEL_MAX = 255
private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8
private const val MAX_BED_NOTES = 64
private const val MAX_COLORS = 4096
private const val RELAYOUT_SECONDS = 2.0
private const val TWO_PI = 2 * PI
private const val DEGREES_PER_TURN = 360

/** Light every node shows at rest, of full. */
private const val BASE = 0.1f

/** How far the music's own notes, the ones no node stands for, lift every node. */
private const val BED_LIFT = 0.15f
private const val BED_TAU_SECONDS = 1.5

/** A node's own note. */
private const val PULSE = 0.6f
private const val PULSE_TAU_SECONDS = 0.35

/** A node's packet, as the visual's ripple; an echo flashes at [ECHO] of it. */
private const val FLASH = 0.9f
private const val FLASH_TAU_SECONDS = 0.5
private const val ECHO = 0.4f

/** How bright the strip stays while the connection is down. */
private const val UNLINKED = 0.4f

private val BLACK = Rgb(0, 0, 0)

/**
 * The scene on a strip of LEDs, in node colors. Each node holds its own run of the strip, by bearing from us as the
 * Strands visual hangs them: north in the middle, south at both ends, our own node in the middle too, and a node with
 * no position at a place its number gives it. A node rests dim, flares when its note sounds and flashes when the
 * visual's ripple for its packet does, and the notes that stand for no node lift them all. The night dims the strip as
 * it dims the scene. Arrays are reused, so a frame allocates only the boxed keys of its ripples' lookups.
 */
class StripPainter(private val sampleRate: Int) {
    private var slots = 0
    private var nodes = LongArray(0)
    private var keys = DoubleArray(0)
    private var levels = FloatArray(0)
    private var slotColors = IntArray(0)
    private var orbs = arrayOfNulls<Orb>(0)
    private val slotOf = HashMap<Long, Int>()
    private val colors = LinkedHashMap<Long, Int>()
    private var laidOutSize = -1
    private var laidOutSelf: Long? = null
    private var nextLayoutFrame = 0L
    private var lastFrame = Long.MIN_VALUE

    private val bedDue = LongArray(MAX_BED_NOTES)
    private val bedVelocity = FloatArray(MAX_BED_NOTES)
    private var bedNotes = 0
    private var bed = 0f

    /** Takes a note the composer scheduled; the ones no node stands for lift the whole strip when they sound. */
    fun onNote(note: NoteEvent) {
        if (note.node != null) return
        if (bedNotes == MAX_BED_NOTES) dropBedNote(0)
        bedDue[bedNotes] = note.atFrame
        bedVelocity[bedNotes] = note.velocity.coerceIn(0f, 1f)
        bedNotes++
    }

    /** Paints [scene] at the playback [frame] into the first [leds] pixels of [out], three bytes each. */
    fun paint(scene: SceneModel, frame: Long, leds: Int, out: ByteArray) {
        val dt = if (lastFrame == Long.MIN_VALUE) 0.0 else (frame - lastFrame).coerceAtLeast(0L).toDouble() / sampleRate
        lastFrame = frame
        stepBed(frame, dt)
        val self = scene.anchor?.node
        if (scene.orbs.size != laidOutSize || self != laidOutSelf || frame >= nextLayoutFrame) layout(scene, frame)
        if (slots == 0) {
            out.fill(0, 0, leds * CHANNELS)
            return
        }
        light(scene, frame)
        val gain = scene.dim.toFloat() * if (scene.linked) 1f else UNLINKED
        for (led in 0 until leds) {
            val first = (led.toLong() * slots / leds).toInt()
            val end = maxOf(first + 1, ((led + 1).toLong() * slots / leds).toInt())
            var r = 0f
            var g = 0f
            var b = 0f
            for (s in first until end) {
                val c = slotColors[s]
                val l = levels[s] * gain
                r = maxOf(r, (c shr RED_SHIFT and CHANNEL_MAX) * l)
                g = maxOf(g, (c shr GREEN_SHIFT and CHANNEL_MAX) * l)
                b = maxOf(b, (c and CHANNEL_MAX) * l)
            }
            out[led * CHANNELS] = channel(r)
            out[led * CHANNELS + 1] = channel(g)
            out[led * CHANNELS + 2] = channel(b)
        }
    }

    private fun stepBed(frame: Long, dt: Double) {
        bed *= exp(-dt / BED_TAU_SECONDS).toFloat()
        var i = 0
        while (i < bedNotes) {
            if (bedDue[i] <= frame) {
                bed = maxOf(bed, bedVelocity[i])
                dropBedNote(i)
            } else {
                i++
            }
        }
    }

    private fun dropBedNote(i: Int) {
        bedDue.copyInto(bedDue, i, i + 1, bedNotes)
        bedVelocity.copyInto(bedVelocity, i, i + 1, bedNotes)
        bedNotes--
    }

    /** Each slot's level this frame, before the night and the connection dim it. */
    private fun light(scene: SceneModel, frame: Long) {
        for (s in 0 until slots) {
            var level = BASE + BED_LIFT * bed
            val orb = orbs[s]
            if (orb != null && orb.notePulseFrame != Orb.NEVER && frame >= orb.notePulseFrame) {
                level += PULSE * orb.notePulseStrength * fade(frame - orb.notePulseFrame, PULSE_TAU_SECONDS)
            }
            levels[s] = level
        }
        val ripples = scene.ripples
        for (i in ripples.indices) {
            val ripple = ripples[i]
            val s = slotOf[ripple.node]
            if (s != null && frame >= ripple.startFrame) {
                val echo = if (ripple.echo == 0) 1f else ECHO
                levels[s] += FLASH * ripple.strength * echo * fade(frame - ripple.startFrame, FLASH_TAU_SECONDS)
            }
        }
        for (s in 0 until slots) levels[s] = levels[s].coerceAtMost(1f)
    }

    private fun fade(frames: Long, tauSeconds: Double): Float = exp(-frames / (tauSeconds * sampleRate)).toFloat()

    private fun layout(scene: SceneModel, frame: Long) {
        val self = scene.anchor?.node
        val count = scene.orbs.size + if (self != null) 1 else 0
        if (nodes.size < count) {
            nodes = LongArray(count)
            keys = DoubleArray(count)
            levels = FloatArray(count)
            slotColors = IntArray(count)
            orbs = arrayOfNulls(count)
        }
        val origin = scene.origin
        var n = 0
        if (self != null) {
            nodes[n] = self
            keys[n] = PI
            orbs[n] = null
            n++
        }
        for (orb in scene.orbs) {
            nodes[n] = orb.node
            keys[n] = stripKey(orb.node, origin, orb.position)
            orbs[n] = orb
            n++
        }
        sortByKey(n)
        slotOf.clear()
        for (s in 0 until n) {
            slotOf[nodes[s]] = s
            slotColors[s] = color(nodes[s])
        }
        for (s in n until orbs.size) orbs[s] = null
        slots = n
        laidOutSize = scene.orbs.size
        laidOutSelf = self
        nextLayoutFrame = frame + (RELAYOUT_SECONDS * sampleRate).toLong()
    }

    /** Insertion sort of the first [n] slots by key, number breaking ties; it runs at most every couple of seconds. */
    private fun sortByKey(n: Int) {
        for (i in 1 until n) {
            val key = keys[i]
            val node = nodes[i]
            val orb = orbs[i]
            var j = i - 1
            while (j >= 0 && sortsAfter(j, key, node)) {
                keys[j + 1] = keys[j]
                nodes[j + 1] = nodes[j]
                orbs[j + 1] = orbs[j]
                j--
            }
            keys[j + 1] = key
            nodes[j + 1] = node
            orbs[j + 1] = orb
        }
    }

    /** Whether slot [j] belongs after a node [node] at [key]: by key, and by number at the same key. */
    private fun sortsAfter(j: Int, key: Double, node: Long): Boolean =
        keys[j] > key || (keys[j] == key && nodes[j] > node)

    private fun color(node: Long): Int = colors[node] ?: run {
        val rgb = nodeRgb(node, BLACK)
        val packed = (rgb.r shl RED_SHIFT) or (rgb.g shl GREEN_SHIFT) or rgb.b
        if (colors.size >= MAX_COLORS) colors.remove(colors.keys.first())
        colors[node] = packed
        packed
    }
}

private fun channel(value: Float): Byte = value.toInt().coerceIn(0, CHANNEL_MAX).toByte()

/**
 * Where [node] sits along the strip, 0 until 2π: its bearing from [origin] turned half a turn, so south is at both ends
 * and north in the middle. A node with no position, or with nowhere to measure from, takes a bearing from its number.
 */
internal fun stripKey(node: Long, origin: GeoPoint?, position: GeoPoint?): Double {
    if (origin == null || position == null) return node.mod(DEGREES_PER_TURN) * TWO_PI / DEGREES_PER_TURN
    val east = (position.lon - origin.lon) * cos(origin.lat * PI / (DEGREES_PER_TURN / 2))
    val north = position.lat - origin.lat
    return if (east == 0.0 && north == 0.0) PI else (atan2(east, north) + PI).mod(TWO_PI)
}
