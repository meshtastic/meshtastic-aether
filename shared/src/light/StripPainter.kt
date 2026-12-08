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
private const val MAX_PENDING_NOTES = 64
private const val MAX_COLORS = 4096
private const val RELAYOUT_SECONDS = 2.0
private const val TWO_PI = 2 * PI
private const val DEGREES_PER_TURN = 360
private const val HALF_TURN_DEGREES = 180.0

/** Spreads node numbers before they are summed into the roster fingerprint (the 64-bit golden ratio). */
private const val SPREAD = -0x61c8864680b583ebL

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
 * visual's ripple for its packet does, and the notes that stand for no node lift them all. Our own node has no orb, so
 * its notes are kept here. The night dims the strip as it dims the scene. Arrays are reused, so a frame allocates only
 * the roster's iterator and the boxed keys of its ripples' lookups.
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
    private var laidOutRoster = 0L
    private var laidOutSelf: Long? = null
    private var nextLayoutFrame = 0L
    private var lastFrame = Long.MIN_VALUE

    private val bedNotes = DueNotes()
    private var bed = 0f
    private val selfNotes = DueNotes()
    private var selfPulseFrame = Orb.NEVER
    private var selfPulseStrength = 0f

    /**
     * Takes a note the composer scheduled: the ones no node stands for lift the whole strip when they sound, and our
     * own node's flare its slot. Other nodes' notes reach the strip through their orbs.
     */
    fun onNote(note: NoteEvent) {
        val velocity = note.velocity.coerceIn(0f, 1f)
        when (note.node) {
            null -> bedNotes.add(note.atFrame, velocity)
            laidOutSelf -> selfNotes.add(note.atFrame, velocity)
        }
    }

    /** Paints [scene] at the playback [frame] into the first [leds] pixels of [out], three bytes each. */
    fun paint(scene: SceneModel, frame: Long, leds: Int, out: ByteArray) {
        val dt = if (lastFrame == Long.MIN_VALUE) 0.0 else (frame - lastFrame).coerceAtLeast(0L).toDouble() / sampleRate
        lastFrame = frame
        stepNotes(frame, dt)
        val self = scene.anchor?.node
        val roster = rosterFingerprint(scene)
        val moved = scene.orbs.size != laidOutSize || roster != laidOutRoster || self != laidOutSelf
        if (moved || frame >= nextLayoutFrame) layout(scene, frame, roster)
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

    private fun stepNotes(frame: Long, dt: Double) {
        bed *= exp(-dt / BED_TAU_SECONDS).toFloat()
        if (bedNotes.takeDue(frame)) bed = maxOf(bed, bedNotes.strongest)
        if (selfNotes.takeDue(frame)) {
            selfPulseFrame = selfNotes.strongestAt
            selfPulseStrength = selfNotes.strongest
        }
    }

    /** Which nodes the scene holds, as an order-free sum; a node swapped for another at the same count changes it. */
    private fun rosterFingerprint(scene: SceneModel): Long {
        var sum = 0L
        for (orb in scene.orbs) sum += orb.node * SPREAD
        return sum
    }

    /** Each slot's level this frame, before the night and the connection dim it. */
    private fun light(scene: SceneModel, frame: Long) {
        for (s in 0 until slots) {
            var level = BASE + BED_LIFT * bed
            val orb = orbs[s]
            val pulseFrame = orb?.notePulseFrame ?: if (nodes[s] == laidOutSelf) selfPulseFrame else Orb.NEVER
            val pulseStrength = orb?.notePulseStrength ?: selfPulseStrength
            if (pulseFrame != Orb.NEVER && frame >= pulseFrame) {
                level += PULSE * pulseStrength * fade(frame - pulseFrame, PULSE_TAU_SECONDS)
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

    private fun layout(scene: SceneModel, frame: Long, roster: Long) {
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
        laidOutRoster = roster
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

/** Notes waiting to sound, the oldest dropped past [MAX_PENDING_NOTES]; [takeDue] reports the strongest come due. */
private class DueNotes {
    private val due = LongArray(MAX_PENDING_NOTES)
    private val velocity = FloatArray(MAX_PENDING_NOTES)
    private var count = 0
    var strongest = 0f
        private set
    var strongestAt = 0L
        private set

    fun add(atFrame: Long, strength: Float) {
        if (count == MAX_PENDING_NOTES) drop(0)
        due[count] = atFrame
        velocity[count] = strength
        count++
    }

    /** Drops every note due by [frame]; true when there was one, the strongest in [strongest] and [strongestAt]. */
    fun takeDue(frame: Long): Boolean {
        var any = false
        var i = 0
        while (i < count) {
            if (due[i] <= frame) {
                if (!any || velocity[i] > strongest) {
                    strongest = velocity[i]
                    strongestAt = due[i]
                }
                any = true
                drop(i)
            } else {
                i++
            }
        }
        return any
    }

    private fun drop(i: Int) {
        due.copyInto(due, i, i + 1, count)
        velocity.copyInto(velocity, i, i + 1, count)
        count--
    }
}

/**
 * Where [node] sits along the strip, 0 until 2π: its bearing from [origin] turned half a turn, so south is at both ends
 * and north in the middle. A node with no position, or with nowhere to measure from, takes a bearing from its number.
 */
internal fun stripKey(node: Long, origin: GeoPoint?, position: GeoPoint?): Double {
    if (origin == null || position == null) return node.mod(DEGREES_PER_TURN) * TWO_PI / DEGREES_PER_TURN
    val lon = position.lon - origin.lon + HALF_TURN_DEGREES
    val westToEast = lon.mod(DEGREES_PER_TURN.toDouble()) - HALF_TURN_DEGREES
    val east = westToEast * cos(origin.lat * PI / HALF_TURN_DEGREES)
    val north = position.lat - origin.lat
    return if (east == 0.0 && north == 0.0) PI else (atan2(east, north) + PI).mod(TWO_PI)
}
