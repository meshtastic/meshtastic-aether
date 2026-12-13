package org.meshtastic.aether.fireplace

import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.music.Voice
import kotlin.math.ln
import kotlin.math.pow

/** Crackle classes: tiny high ticks, medium snaps and now and then a pop with a low thump. */
private const val TICK_SHARE = 0.55
private const val SNAP_SHARE = 0.33

private class SnapShape(
    val lowHz: Double,
    val highHz: Double,
    val velLow: Float,
    val velHigh: Float,
    val holdSec: Double,
)

private val TICK = SnapShape(2500.0, 6500.0, 0.5f, 1.2f, 0.012)
private val SNAP = SnapShape(1000.0, 2800.0, 0.9f, 1.5f, 0.04)
private val POP = SnapShape(200.0, 600.0, 0.8f, 1.5f, 0.08)
private const val CRACKLE_PAN = 0.7f
private const val CRACKLE_SEND = 0.1f
private const val MIN_RATE = 0.1

/** Brighter hours push the crackle band up by this much either way of its middle. */
private const val BRIGHT_SKEW = 0.4
private const val BRIGHT_FLOOR = 0.8

/**
 * Crackle comes in clusters: a share of the snaps arrive in bursts of [BURST_MIN] to [BURST_MAX] over 50 to 300 ms, the
 * rest alone, and the rate of both swells and lulls with a slow random activity (a few incommensurate sines, squared,
 * mean one), so the fire is doubly stochastic and not a flat Poisson stream.
 */
private const val BURST_SHARE = 0.4
private const val BURST_MIN = 3
private const val BURST_MAX = 8
private const val BURST_MIN_SEC = 0.05
private const val BURST_MAX_SEC = 0.3
private const val BURST_PAN_JITTER = 0.15f
private const val BURST_LEAD_VEL = 1f
private const val BURST_TAIL_VEL = 0.7f
private const val BURST_TAIL_SPREAD = 0.5f

/** A log settling in the grate: a low wooden knock. */
private const val KNOCK_VEL = 0.3f
private const val KNOCK_SECONDS = 0.22
private const val KNOCK_SEND = 0.3f
private const val KNOCK_BRIGHT = 0.2f
private const val KNOCK_PAN = 0.4f

/** The hour: a log settles with a thump and the fire spits for a moment. */
private const val SETTLE_VEL = 0.5f
private const val SETTLE_SEND = 0.3f
private const val SETTLE_PAN = 0.2f
private const val FLURRY_CRACKLES = 6
private const val FLURRY_MIN_GAP_SECONDS = 0.03
private const val FLURRY_MAX_GAP_SECONDS = 0.15

/**
 * The fire itself, off any grid since a fire keeps no time: crackles at random moments, a log knocking now and then,
 * and a settle on the hour. It keeps where its next crackle and knock fall, so overlapping lookahead windows play each
 * one once. The wood (band stretch) changes only at a knock.
 */
internal class FireplaceHearth(private val rng: Rng, private val sampleRate: Int) {
    private var nextSingle = -1L
    private var nextBurst = -1L
    private val queued = ArrayList<NoteEvent>()
    private val activity = HearthActivity(rng)
    private var nextKnock = -1L

    /** The wood in the grate now: packets and crackles pitch from it, and it changes only at a knock. */
    var wood = 1.0
        private set

    /** The wood the next knock changes to. */
    var woodTarget = 1.0

    /** The hour's brightness, 0..1: the crackle band leans up in the day. */
    var brightness = 0.5f

    /** The hearth over [from, until): [crackleRate] crackles a second on average and a knock now and then. */
    fun emit(from: Long, until: Long, crackleRate: Double, notes: MutableList<NoteEvent>) {
        if (nextSingle < from) nextSingle = from + singleGap(from, crackleRate)
        if (nextBurst < from) nextBurst = from + burstGap(from, crackleRate)
        if (nextKnock < 0L) {
            // The fire is laid with the day's wood, so nothing steps at the first knock.
            wood = woodTarget
            nextKnock = from + knockGap()
        }
        if (nextKnock < from) nextKnock = from
        while (nextSingle < until) {
            notes += crackle(nextSingle, node = null, pan = CRACKLE_PAN * (2 * rng.nextDouble() - 1).toFloat())
            nextSingle += singleGap(nextSingle, crackleRate)
        }
        while (nextBurst < until) {
            queueBurst(nextBurst)
            nextBurst += burstGap(nextBurst, crackleRate)
        }
        var kept = 0
        for (i in queued.indices) {
            val n = queued[i]
            if (n.atFrame < until) notes += n else queued[kept++] = n
        }
        while (queued.size > kept) queued.removeAt(queued.size - 1)
        while (nextKnock < until) {
            wood = woodTarget
            val pitch = FireplacePatterns.bandHz(Voice.Perc, rng.nextLong(), wood)
            val pan = KNOCK_PAN * (2 * rng.nextDouble() - 1).toFloat()
            val frames = (KNOCK_SECONDS * sampleRate).toLong()
            notes += NoteEvent(nextKnock, Voice.Perc, pitch, KNOCK_VEL, pan, KNOCK_SEND, frames, KNOCK_BRIGHT)
            nextKnock += knockGap()
        }
    }

    /** The hour's settle at [at]: a thump, then a flurry of crackles. */
    fun settle(at: Long, notes: MutableList<NoteEvent>) {
        val pitch = FireplacePatterns.bandHz(Voice.Kick, rng.nextLong(), wood)
        val frames = (FireplacePatterns.seconds(Voice.Kick) * sampleRate).toLong()
        notes += NoteEvent(at, Voice.Kick, pitch, SETTLE_VEL, SETTLE_PAN, SETTLE_SEND, frames, KNOCK_BRIGHT)
        var t = at
        repeat(FLURRY_CRACKLES) {
            val gap = FLURRY_MIN_GAP_SECONDS + (FLURRY_MAX_GAP_SECONDS - FLURRY_MIN_GAP_SECONDS) * rng.nextDouble()
            t += (gap * sampleRate).toLong()
            notes += crackle(t, node = null, pan = CRACKLE_PAN * (2 * rng.nextDouble() - 1).toFloat())
        }
    }

    /** One snap at [at]: mostly a tiny high tick, sometimes a snap, now and then a pop with a low thump. */
    fun crackle(
        at: Long,
        node: Long?,
        pan: Float,
        azimuth: Float = Float.NaN,
        velocityScale: Float = 1f,
    ): NoteEvent {
        val roll = rng.nextDouble()
        val skew = wood * (BRIGHT_FLOOR + BRIGHT_SKEW * brightness)
        val shape = when {
            roll < TICK_SHARE -> TICK
            roll < TICK_SHARE + SNAP_SHARE -> SNAP
            else -> POP
        }
        val pitch = logRange(shape.lowHz, shape.highHz) * skew
        val vel = shape.velLow + (shape.velHigh - shape.velLow) * rng.nextDouble().toFloat()
        val frames = (shape.holdSec * sampleRate).toLong()
        return NoteEvent(
            at, Voice.Clap, pitch, vel * velocityScale, pan, CRACKLE_SEND, frames, brightness, node, azimuth,
        )
    }

    /** A burst of 3 to 8 snaps over 50 to 300 ms from one place in the fire, the first the loudest. */
    private fun queueBurst(at: Long) {
        val count = BURST_MIN + rng.nextInt(BURST_MAX - BURST_MIN + 1)
        val span = BURST_MIN_SEC + (BURST_MAX_SEC - BURST_MIN_SEC) * rng.nextDouble()
        val centre = CRACKLE_PAN * (2 * rng.nextDouble() - 1).toFloat()
        val offsets = DoubleArray(count - 1) { rng.nextDouble() * span }
        offsets.sort()
        for (k in 0 until count) {
            val offset = if (k == 0) 0.0 else offsets[k - 1]
            val pan = (centre + BURST_PAN_JITTER * (2 * rng.nextDouble() - 1).toFloat()).coerceIn(-1f, 1f)
            val tail = BURST_TAIL_VEL * (1f - BURST_TAIL_SPREAD * rng.nextDouble().toFloat())
            val scale = if (k == 0) BURST_LEAD_VEL else tail
            queued += crackle(at + (offset * sampleRate).toLong(), node = null, pan = pan, velocityScale = scale)
        }
    }

    private fun singleGap(at: Long, rate: Double): Long = thinnedGap(at, (1.0 - BURST_SHARE) * rate)

    private fun burstGap(at: Long, rate: Double): Long =
        thinnedGap(at, BURST_SHARE * rate / ((BURST_MIN + BURST_MAX) / 2.0))

    /** Frames from [at] to the next arrival of a process whose rate is [rate] times the activity (Lewis thinning). */
    private fun thinnedGap(at: Long, rate: Double): Long {
        val top = rate.coerceAtLeast(MIN_RATE) * activity.max
        var t = at
        do {
            t += (-ln(1.0 - rng.nextDouble()) / top * sampleRate).toLong().coerceAtLeast(1L)
        } while (rng.nextDouble() * activity.max >= activity.at(t.toDouble() / sampleRate))
        return t - at
    }

    private fun knockGap(): Long {
        val seconds = FireplacePatterns.KNOCK_MEAN_SECONDS +
            FireplacePatterns.KNOCK_SPREAD_SECONDS * (2 * rng.nextDouble() - 1)
        return (seconds * sampleRate).toLong()
    }

    private fun logRange(lo: Double, hi: Double): Double = lo * (hi / lo).pow(rng.nextDouble())
}
