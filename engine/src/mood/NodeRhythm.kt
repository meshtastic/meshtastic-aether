package org.meshtastic.aether.mood

import kotlin.math.abs
import kotlin.math.round

/** What a picture needs of the mesh's rhythm: safe to read from any thread once handed out. */
interface RhythmLook {
    /** 1.0 for a node on time or that does not beacon, easing to [OVERDUE_FADE_FLOOR] at [OVERDUE_GONE] periods. */
    fun fade(node: Long): Double

    /** The node's share, 0..1, of the packets relayed in the last 45 minutes; 0 unless it is a top relayer. */
    fun relayShare(node: Long): Double
}

/**
 * What the mesh's own rhythm says about a node, read-only and live: for the thread that feeds the mood. Every answer
 * is neutral (0, or 1.0 for [fade]) for a node nothing is known about, and [NONE] knows nothing.
 */
interface RhythmView : RhythmLook {
    /** Seconds between a beaconing node's packets, from its recent gaps; 0 for a node that does not beacon. */
    fun periodSeconds(node: Long): Double

    /** 0..1: the share of the node's recent gaps within a fifth of its period; 0 for a node that does not beacon. */
    fun regularity(node: Long): Double

    /** Time since the node's last packet of any kind, in its own periods; 0 when it does not beacon. */
    fun overdue(node: Long, nowMillis: Long): Double

    /** [fade] as of [nowMillis]. */
    fun fade(node: Long, nowMillis: Long): Double

    companion object {
        val NONE: RhythmView = object : RhythmView {
            override fun periodSeconds(node: Long) = 0.0
            override fun regularity(node: Long) = 0.0
            override fun overdue(node: Long, nowMillis: Long) = 0.0
            override fun fade(node: Long, nowMillis: Long) = 1.0
            override fun fade(node: Long) = 1.0
            override fun relayShare(node: Long) = 0.0
        }
    }
}

/** A beaconing node this many periods overdue starts to fade, and is at the floor by [OVERDUE_GONE]. */
const val OVERDUE_FADE_START = 2.0
const val OVERDUE_GONE = 3.0
const val OVERDUE_FADE_FLOOR = 0.35

/** A beaconing node heard again after this many periods of silence has returned; one lost beacon stays under it. */
const val RETURN_AFTER = 2.5

/** A clock beacons when at least this share of its gaps is within [NodeRhythm.ON_TIME] of its period. */
const val REGULAR_MIN = 0.75

private const val MAX_MISSED = 3.0

/** True when [gap] is two or three periods to within [NodeRhythm.ON_TIME] of one: lost beats, not a new pace. */
private fun missedBeats(gap: Double, period: Double): Boolean {
    val beats = round(gap / period)
    return beats >= 2.0 && beats <= MAX_MISSED && abs(gap - beats * period) <= NodeRhythm.ON_TIME * period
}

/** The last [NodeRhythm.GAPS] gaps of each clock, and the period and regularity they give. */
private class GapLog(slots: Int) {
    private val gaps = DoubleArray(slots * NodeRhythm.GAPS)
    private val scratch = DoubleArray(NodeRhythm.GAPS)
    val count = IntArray(slots)
    private val head = IntArray(slots)
    val period = DoubleArray(slots)
    val regular = DoubleArray(slots)

    fun clear(i: Int) {
        count[i] = 0
        head[i] = 0
        period[i] = 0.0
        regular[i] = 0.0
    }

    fun move(from: Int, to: Int) {
        count[to] = count[from]
        head[to] = head[from]
        period[to] = period[from]
        regular[to] = regular[from]
        for (k in 0 until NodeRhythm.GAPS) gaps[to * NodeRhythm.GAPS + k] = gaps[from * NodeRhythm.GAPS + k]
    }

    /** Stores [gap] seconds; the period is the median once [NodeRhythm.MIN_GAPS] are in and enough sit near it. */
    fun record(i: Int, gap: Double) {
        val base = i * NodeRhythm.GAPS
        gaps[base + head[i]] = gap
        head[i] = (head[i] + 1) % NodeRhythm.GAPS
        if (count[i] < NodeRhythm.GAPS) count[i]++
        val n = count[i]
        if (n < NodeRhythm.MIN_GAPS) return
        for (k in 0 until n) scratch[k] = gaps[base + k]
        val med = median(scratch, n)
        var near = 0
        for (k in 0 until n) if (abs(gaps[base + k] - med) <= NodeRhythm.ON_TIME * med) near++
        regular[i] = near.toDouble() / n
        period[i] = if (regular[i] >= REGULAR_MIN) med else 0.0
    }
}

/** The running share of judged packets that were on schedule, over about the last 50. */
private class ScheduleShare {
    private var judged = 0
    private var onTime = 0.0

    val value: Double get() = if (judged == 0) NEUTRAL else onTime
    val confidence: Double get() = ramp(judged.toDouble(), FULL_CONFIDENCE_JUDGED)

    fun judge(early: Boolean) {
        judged++
        onTime += ((if (early) 1.0 else 0.0) - onTime) * maxOf(1.0 / judged, 1.0 / WINDOW)
    }

    private companion object {
        const val WINDOW = 50.0
        const val FULL_CONFIDENCE_JUDGED = 20.0
        const val NEUTRAL = 0.5
    }
}

/**
 * Learns beacon periods from the gaps between a node's packets of one kind (a node mixes timers for position,
 * telemetry and node info, so each kind is its own clock), in session only. A packet under [MIN_GAP_MS] after the
 * last of its clock is part of the same beat; a gap over [MAX_GAP_MS] restarts it. The period is the median of the
 * last [GAPS] gaps, so one lost packet does not move it, and a clock beacons only once [MIN_GAPS] gaps are in and at
 * least [REGULAR_MIN] of them are within [ON_TIME] of the period; a node is asked about through its most regular
 * clock, and a node with none keeps today's behavior. A gap of two or three periods from a beaconing clock is
 * missed beats, not rhythm, and is not learned from; any other gap is, so a clock that changes pace unlearns its
 * old period. A node is silent only while none of its clocks is heard. Memory is fixed at [MAX_NODES] clocks (the
 * longest silent makes room) and no packet allocates. [scheduled] is the share of packets from beaconing clocks that
 * landed within [ON_TIME] of one period: how machine-like the mesh's traffic is. Single-threaded.
 */
class NodeRhythm {
    private val keys = LongArray(MAX_NODES)
    private val owners = LongArray(MAX_NODES)
    private val lastMs = LongArray(MAX_NODES)
    private val log = GapLog(MAX_NODES)
    private var size = 0
    private val share = ScheduleShare()

    /** Clocks with a slot. */
    val tracked: Int get() = size

    /** Counts nodes coming back after [RETURN_AFTER] periods or more of silence; [returnedNode] is the last. */
    var returns = 0
        private set
    var returnedNode = 0L
        private set

    /** The period in seconds the last packet beat on when it was a beat of its node's most regular clock, else 0. */
    var beatSeconds = 0.0
        private set

    /** 0..1: the running share of judged packets that were on schedule, 0.5 until any was judged. */
    val scheduled: Double get() = share.value

    /** Trust in [scheduled]: ramps with the packets judged. */
    val scheduledConfidence: Double get() = share.confidence

    /** A packet of [kind] from [node]; [kind] is any small number that names the packet's type. */
    fun onPacket(node: Long, kind: Int, atMillis: Long) {
        beatSeconds = 0.0
        if (overdue(node, atMillis) >= RETURN_AFTER) {
            returns++
            returnedNode = node
        }
        val key = node or (kind.toLong() shl KIND_SHIFT)
        var i = size - 1
        while (i >= 0 && keys[i] != key) i--
        if (i < 0) {
            add(key, node, atMillis)
            return
        }
        val gapMs = atMillis - lastMs[i]
        if (gapMs < MIN_GAP_MS) return
        val gap = gapMs / MS_PER_SECOND
        val period = log.period[i]
        if (gapMs > MAX_GAP_MS) {
            log.clear(i)
        } else if (period <= 0.0 || !missedBeats(gap, period)) {
            if (period > 0.0) share.judge(abs(gap - period) <= ON_TIME * period)
            log.record(i, gap)
        }
        lastMs[i] = atMillis
        if (i == indexOf(node)) beatSeconds = log.period[i]
    }

    fun forget(node: Long) {
        var i = 0
        while (i < size) if (owners[i] == node) remove(i) else i++
    }

    fun periodSeconds(node: Long): Double = indexOf(node).let { if (it < 0) 0.0 else log.period[it] }

    fun regularity(node: Long): Double = indexOf(node).let { if (it < 0) 0.0 else log.regular[it] }

    fun overdue(node: Long, nowMillis: Long): Double {
        val i = indexOf(node)
        if (i < 0) return 0.0
        var last = lastMs[i]
        for (k in 0 until size) if (owners[k] == node && lastMs[k] > last) last = lastMs[k]
        return ((nowMillis - last).coerceAtLeast(0L) / MS_PER_SECOND) / log.period[i]
    }

    fun fade(node: Long, nowMillis: Long): Double {
        val late = overdue(node, nowMillis)
        val t = ((late - OVERDUE_FADE_START) / (OVERDUE_GONE - OVERDUE_FADE_START)).coerceIn(0.0, 1.0)
        return 1.0 - (1.0 - OVERDUE_FADE_FLOOR) * t
    }

    /** Writes each beaconing node fading at [nowMillis] and its [fade] into [nodes] and [fades]; returns how many. */
    internal fun fading(nowMillis: Long, nodes: LongArray, fades: DoubleArray): Int {
        var n = 0
        for (i in 0 until size) {
            if (log.period[i] <= 0.0 || n == nodes.size) continue
            val node = owners[i]
            var seen = false
            for (k in 0 until n) if (nodes[k] == node) seen = true
            val f = if (seen) 1.0 else fade(node, nowMillis)
            if (f < 1.0) {
                nodes[n] = node
                fades[n++] = f
            }
        }
        return n
    }

    /** The most regular beaconing clock of [node], or -1 when none beacons. */
    private fun indexOf(node: Long): Int {
        var best = -1
        for (i in 0 until size) {
            if (owners[i] != node || log.period[i] <= 0.0) continue
            if (best < 0 || log.regular[i] > log.regular[best]) best = i
        }
        return best
    }

    private fun add(key: Long, node: Long, atMillis: Long) {
        if (size == MAX_NODES) {
            var oldest = 0
            for (i in 1 until size) if (lastMs[i] < lastMs[oldest]) oldest = i
            remove(oldest)
        }
        val i = size++
        keys[i] = key
        owners[i] = node
        lastMs[i] = atMillis
        log.clear(i)
    }

    private fun remove(i: Int) {
        val last = --size
        if (i == last) return
        keys[i] = keys[last]
        owners[i] = owners[last]
        lastMs[i] = lastMs[last]
        log.move(last, i)
    }

    companion object {
        const val MAX_NODES = 256
        const val GAPS = 7

        /** Gaps a clock needs before it can be called a beacon. */
        const val MIN_GAPS = 4
        private const val KIND_SHIFT = 48
        const val MIN_GAP_MS = 10_000L
        const val MAX_GAP_MS = 8L * 3600 * 1000

        /** A gap off the period by more than this share of it is not on schedule. */
        const val ON_TIME = 0.2
        private const val MS_PER_SECOND = 1000.0
    }
}

/** The fading nodes and the top relayers as they stood at one moment. */
private class RhythmFrame(val faded: LongArray, val fades: DoubleArray, val top: LongArray, val shares: DoubleArray) :
    RhythmLook {
    override fun fade(node: Long): Double {
        for (i in faded.indices) if (faded[i] == node) return fades[i]
        return 1.0
    }

    override fun relayShare(node: Long): Double {
        if (node != 0L) for (i in top.indices) if (top[i] == node) return shares[i]
        return 0.0
    }
}

/** [nodes]' rhythm and [relays]' shares as one view, reading time from the mood's clock when asked without one. */
internal class RhythmReadout(private val nodes: NodeRhythm, private val relays: RelayTally) : RhythmView {
    private var clock = Long.MIN_VALUE
    private val fadedScratch = LongArray(NodeRhythm.MAX_NODES)
    private val fadeScratch = DoubleArray(NodeRhythm.MAX_NODES)
    private var frame = RhythmFrame(LongArray(0), DoubleArray(0), LongArray(0), DoubleArray(0))

    /** The view as it stands now, for another thread to keep; a new copy only when something in it moved. */
    fun freeze(): RhythmLook {
        if (nodes.tracked == 0 && relays.relayed == 0) return RhythmView.NONE
        val n = if (clock == Long.MIN_VALUE) 0 else nodes.fading(clock, fadedScratch, fadeScratch)
        val last = frame
        var same = n == 0 && last.faded.isEmpty() && last.top.size == relays.named
        for (i in last.top.indices) {
            if (same && (last.top[i] != relays.topNode(i) || last.shares[i] != relays.topShare(i))) same = false
        }
        if (!same) {
            val top = relays.named
            frame = RhythmFrame(
                fadedScratch.copyOf(n),
                fadeScratch.copyOf(n),
                LongArray(top) { relays.topNode(it) },
                DoubleArray(top) { relays.topShare(it) },
            )
        }
        return frame
    }

    /** Moves the clock the one-argument [fade] reads, never backwards. */
    fun advanceTo(nowMillis: Long) {
        if (nowMillis > clock) clock = nowMillis
    }

    override fun periodSeconds(node: Long) = nodes.periodSeconds(node)
    override fun regularity(node: Long) = nodes.regularity(node)
    override fun overdue(node: Long, nowMillis: Long) = nodes.overdue(node, nowMillis)
    override fun fade(node: Long, nowMillis: Long) = nodes.fade(node, nowMillis)
    override fun fade(node: Long) = if (clock == Long.MIN_VALUE) 1.0 else nodes.fade(node, clock)
    override fun relayShare(node: Long) = relays.share(node)
}
