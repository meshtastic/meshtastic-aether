package org.meshtastic.aether.mood

import org.meshtastic.aether.mesh.ConnectionState
import org.meshtastic.aether.mesh.MAX_HOP_LIMIT
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.lowByte
import org.meshtastic.aether.mesh.snrFloorDb
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/**
 * The mood signals at one instant. Each signal is 0..1 with a confidence 0..1; a signal with no data holds its neutral
 * (0.5) and confidence 0. The trends are -1..1: [pressureTrend], [temperatureTrend] and [batteryTrend] are per-node
 * 3 h changes (median) as a fraction of a full-scale change, [activityTrend] is the change of relative activity over
 * 30 minutes.
 */
data class MoodSnapshot(
    val nowMillis: Long,
    val activity: Double,
    val activityConfidence: Double,
    val reach: Double,
    val reachConfidence: Double,
    val linkQuality: Double,
    val linkQualityConfidence: Double,
    val senders: Double,
    val sendersConfidence: Double,
    /** Median temperature over reporting nodes against its own 24 h range. */
    val warmth: Double,
    val warmthConfidence: Double,
    /** Median wind speed as a fraction of 15 m/s. */
    val wind: Double,
    val windConfidence: Double,
    val pressureTrend: Double,
    val pressureTrendConfidence: Double,
    val temperatureTrend: Double,
    val temperatureTrendConfidence: Double,
    val batteryTrend: Double,
    val batteryTrendConfidence: Double,
    val activityTrend: Double,
    val activityTrendConfidence: Double,
    /** Nodes whose battery level changed over the 3 h window: the only ones the battery trend counts. */
    val batteryMovedNodes: Int,
    /** True when the mesh is quiet against its own history (or nothing is known yet) and the link is not warming up. */
    val quiet: Boolean,
    val warmingUp: Boolean,
    /**
     * 0..1 busyness: relative activity, relative sender count and channel utilization (our node's, else the median of
     * the nodes reporting it; without either its weight goes to the others once packets are trusted).
     */
    val density: Double,
    /** 0..1 from relative link quality, as far as it is trusted; 0.5 with no data. */
    val brightness: Double,
    /** 0..1 from relative activity, channel utilization and a poor link. */
    val tension: Double,
    val rotation: RotationTarget,
    val params: ParamValues,
    /** Median channel utilization over the nodes reporting it, as a fraction of 50 percent. */
    val channelUse: Double = 0.0,
    val channelUseConfidence: Double = 0.0,
    /** Time since the last packet, log 10 s (0) to 10 min (1); trusted as far as the packet signals are. */
    val silence: Double = MoodSignal.NEUTRAL.value,
    val silenceConfidence: Double = 0.0,
    /** What our own node's LocalStats say; neutral at zero confidence without them, as always over MQTT. */
    val local: LocalSignals = LocalSignals.NEUTRAL,
    /** 0..1 from recent routing reports of failed deliveries; 0 with none. */
    val friction: Double = 0.0,
    /** 0 an even drip of packets to 1 clumped, 0.5 random arrivals, over the last 10 minutes; neutral until 8 gaps. */
    val burstiness: Double = MoodSignal.NEUTRAL.value,
    val burstinessConfidence: Double = 0.0,
    /** 0..1 share of beacon packets that landed on schedule; 0.5 at confidence 0 without any. */
    val scheduled: Double = MoodSignal.NEUTRAL.value,
    val scheduledConfidence: Double = 0.0,
    /** 0..1 from how many of the top relayers carry the relayed traffic, as far as trusted; 0 with none. */
    val backbone: Double = 0.0,
    /** The nodes' beacon periods and the relayers' shares; knows nothing until one is learned. */
    val rhythm: RhythmView = RhythmView.NONE,
) {
    companion object {
        val NEUTRAL = MoodSnapshot(
            0L, 0.5, 0.0, 0.5, 0.0, 0.5, 0.0, 0.5, 0.0, 0.5, 0.0, 0.0, 0.0,
            0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0, true, false, 0.0, 0.5, 0.15,
            RotationTarget.NEUTRAL, ParamValues.NEUTRAL,
        )
    }
}

/** A signal at or above this confidence is trusted enough to change the phrase speed. */
internal const val TRUSTED_CONFIDENCE = 0.5

/** Three distinct nodes (or senders) behind a signal make it full confidence. */
internal const val FULL_CONFIDENCE_NODES = 3.0

/** Channel utilization (percent) that reads fully loaded; firmware itself backs off well below this. */
internal const val UTIL_FULL_PCT = 50.0

/**
 * Folds mesh events into slow, self-normalized signals and the rotation and parameter values derived from them, plus
 * the short-window pace the composer thins and gates by. Time is the events' own epoch millis; [advance] moves the
 * clock and reads the snapshot. While the link is warming up, packets feed nothing (a connect burst is not the mesh's
 * pace). Single-threaded.
 */
class MeshMood {
    /** The parameters held for this session in place of what the mesh drives; read once per [advance]. */
    var pins: ParamPins = ParamPins.NONE

    private var clock = Long.MIN_VALUE
    private val rate = Decay(ACTIVITY_TAU)
    private val fast = Decay(FAST_TAU)
    private val slow = Decay(SLOW_TAU)
    private val hopsSum = Decay(REACH_TAU)
    private val hopsWeight = Decay(REACH_TAU)
    private val snrSum = Decay(LINK_TAU)
    private val snrWeight = Decay(LINK_TAU)
    private var packets = 0L
    private var firstPacketMs = Long.MIN_VALUE
    private var lastPacketMs = Long.MIN_VALUE
    private val lastHeard = HashMap<Long, Long>()
    private var warming = false
    private val util = SmoothedUtil()
    private val failures = Decay(FRICTION_TAU)
    private val localStats = LocalStatsReader()
    private val radio = RadioRate()
    private val bursts = Burstiness()
    private val connect = ConnectSeed()

    /** Each node's learned beacon periods, and the relay tally behind the backbone. */
    val rhythm = NodeRhythm()
    val relays = RelayTally()
    private val rhythmView = RhythmReadout(rhythm, relays)
    private var relaysAt = Long.MIN_VALUE
    private val rhythmOrNone: RhythmView
        get() = if (rhythm.tracked > 0 || relays.relayed > 0) rhythmView else RhythmView.NONE

    private val activityRange = RollingRange(
        minSpan = 0.5,
        defaultLo = 0.0,
        defaultHi = ln(1.0 + BUSY_PACKETS_PER_MINUTE),
    )
    private val reachRange = RollingRange(minSpan = 1.0, defaultLo = 0.0, defaultHi = MAX_HOP_LIMIT.toDouble())
    private val snrRange = RollingRange(minSpan = 4.0, defaultLo = 0.0, defaultHi = 30.0)
    private val sendersRange = RollingRange(minSpan = 0.7, defaultLo = 0.0, defaultHi = ln(1.0 + BUSY_SENDERS))

    private val activityTrend = ActivityTrend()
    private val readings = NodeReadings()
    private val phraseBand = PhraseBand()
    private var sendersCount = 0
    private var sendersAt = Long.MIN_VALUE

    /** True between `Link(WarmingUp)` and the next link state. */
    val warmingUp: Boolean get() = warming

    /** Packets per second over about 2 s: what ornament thinning reacts to. */
    val fastRate: Double get() = fast.value

    /**
     * Packets per minute over about 5 minutes, unnormalized: how long the mesh's gaps between packets are. The average
     * starts at zero, so for its first minutes it is scaled up by how far it has filled, counting at least
     * [RATE_MIN_FILL_SECONDS] so that a single early packet still reads as a quiet mesh.
     */
    val packetsPerMinute: Double
        get() {
            if (packets == 0L) return 0.0
            val elapsed = max(RATE_MIN_FILL_SECONDS, (clock - firstPacketMs) / MS_PER_SECOND)
            return rate.value / (1.0 - exp(-elapsed / ACTIVITY_TAU)) * SECONDS_PER_MINUTE
        }

    /** Distinct nodes heard within the last [windowMs] before the clock. */
    fun activeNodes(windowMs: Long): Int {
        var n = 0
        for (t in lastHeard.values) if (clock - t <= windowMs) n++
        return n
    }

    fun onEvent(e: MeshEvent) {
        when (e) {
            is MeshEvent.PacketHeard -> {
                sync(e.atMillis)
                if (!warming) onPacket(e)
            }
            is MeshEvent.NodeSeen -> {
                sync(e.atMillis)
                if (warming) seedFrom(e)
            }
            is MeshEvent.NodeGone -> {
                sync(e.atMillis)
                lastHeard.remove(e.node)
                rhythm.forget(e.node)
                readings.forget(e.node)
            }
            is MeshEvent.Environment -> {
                sync(e.atMillis)
                readings.onEnvironment(e)
            }
            is MeshEvent.Health -> {
                sync(e.atMillis)
                readings.onHealth(e)
            }
            is MeshEvent.Vitals -> {
                sync(e.atMillis)
                util.add(e.channelUtilPct)
            }
            is MeshEvent.Stats -> {
                sync(e.atMillis)
                localStats.onStats(e)
                radio.onStats(e)
            }
            is MeshEvent.Connection -> {
                sync(e.atMillis)
                warming = e.state == ConnectionState.WarmingUp
                if (warming) {
                    bursts.breakGap()
                    connect.onWarmUp(e.spreadFactor, heldWeight = max(hopsWeight.value, snrWeight.value))
                }
            }
            else -> Unit
        }
    }

    private fun onPacket(e: MeshEvent.PacketHeard) {
        packets++
        bursts.onPacket(e.atMillis)
        if (firstPacketMs == Long.MIN_VALUE) firstPacketMs = e.atMillis
        lastPacketMs = maxOf(lastPacketMs, e.atMillis)
        rate.add(1.0 / ACTIVITY_TAU)
        fast.add(1.0 / FAST_TAU)
        slow.add(1.0 / SLOW_TAU)
        lastHeard[e.from] = e.atMillis
        rhythm.onPacket(e.from, e.kind.ordinal, e.atMillis)
        // A packet heard straight from its origin carries the origin's own byte: nobody relayed it.
        e.relayByte?.let { if (e.hopsTaken != 0 && it != e.from.lowByte()) relays.onRelay(it, e.atMillis) }
        if (e.routingFailure) failures.add(1.0)
        e.hopsTaken?.let {
            hopsSum.add(it.coerceIn(0, MAX_HOP_LIMIT).toDouble())
            hopsWeight.add(1.0)
        }
        e.snr?.let {
            if (it.isFinite()) {
                snrSum.add(margin(it, connect.snrFloor))
                snrWeight.add(1.0)
            }
        }
    }

    /**
     * A node of the radio's node database at connect: heard within the senders window it counts as a sender, and its
     * hops and SNR (the first [SEED_MAX_NODES] nodes, so the live packets are not swamped) seed reach and link quality.
     */
    private fun seedFrom(e: MeshEvent.NodeSeen) {
        // The radio's clock can run ahead of ours: a node is never heard later than now.
        val heard = minOf(e.lastHeardMillis ?: return, clock)
        if (clock - heard > SENDERS_WINDOW_MS) return
        if (heard > (lastHeard[e.node] ?: Long.MIN_VALUE)) lastHeard[e.node] = heard
        if (connect.take(e.node)) {
            e.hopsAway?.let {
                hopsSum.add(it.coerceIn(0, MAX_HOP_LIMIT).toDouble())
                hopsWeight.add(1.0)
            }
            e.snrDb?.let {
                if (it.isFinite()) {
                    snrSum.add(margin(it, connect.snrFloor))
                    snrWeight.add(1.0)
                }
            }
        }
    }

    private fun sync(ms: Long) {
        if (clock != Long.MIN_VALUE && ms <= clock) return
        clock = ms
        rate.advance(ms)
        fast.advance(ms)
        slow.advance(ms)
        hopsSum.advance(ms)
        hopsWeight.advance(ms)
        snrSum.advance(ms)
        snrWeight.advance(ms)
        failures.advance(ms)
    }

    /**
     * Moves the clock to [nowMillis] (never backwards) and returns the signals, rotation target and parameters at that
     * time.
     */
    fun advance(nowMillis: Long): MoodSnapshot {
        sync(nowMillis)
        val now = clock
        val s = readSignals(now)

        val choice =
            RotationTargets.chooseDirection(s.pressureTrend, s.temperatureTrend, s.batteryTrend, s.activityTrend)
        val rotation = rotationFor(s, choice)

        // The 5 minute activity is too slow to tell a burst from a lull: the 60 s pace, on the same self-normalized
        // scale, drives quiet and density.
        val paceRate = blend(slow.value, filled(firstPacketMs, now, SLOW_TAU), radio.perSecond(now), phoneShare = 1.0)
        val pace = if (paceRate != null) activityRange.normalize(ln(1.0 + paceRate * SECONDS_PER_MINUTE)) else 0.0
        val rateN = pace * s.activity.confidence
        // Our own node's channel utilization when it reports one (never over MQTT), else the mesh's median.
        val ownUtil = util.value
        val utilN = if (ownUtil != null) clamp01(ownUtil / UTIL_FULL_PCT) else s.channel.value * s.channel.confidence
        val utilConfidence = if (ownUtil != null) 1.0 else s.channel.confidence
        // With no channel use at all its share of the blend goes to the other terms, but only as far as the packet
        // signals are trusted, so a mood with no data keeps its neutral values.
        val untrustedUtil = (1.0 - utilConfidence) * s.activity.confidence
        val brightness = lerp(MoodSignal.NEUTRAL.value, s.link.value, s.link.confidence)
        val silence = if (packets <= 0) MoodSignal.NEUTRAL else silenceSignal(lastPacketMs, now, dataConfidence(now))
        val local = localStats.read(now)
        // Our node's share of its node database heard lately joins the senders when LocalStats report it.
        val sendersN = (s.senders.value * s.senders.confidence + local.online * local.onlineConfidence) /
            maxOf(1.0, s.senders.confidence + local.onlineConfidence)
        val friction = 1.0 - exp(-failures.value / FRICTION_FAILURES)
        rhythmView.advanceTo(now)
        if (relaysAt == Long.MIN_VALUE || now - relaysAt >= SENDERS_REFRESH_MS) {
            relaysAt = now
            relays.refresh(now, lastHeard.keys)
        }
        return MoodSnapshot(
            now, s.activity.value, s.activity.confidence, s.reach.value, s.reach.confidence,
            s.link.value, s.link.confidence, s.senders.value, s.senders.confidence,
            s.warmth.value, s.warmth.confidence, s.wind.value, s.wind.confidence,
            s.pressureTrend.value, s.pressureTrend.confidence, s.temperatureTrend.value, s.temperatureTrend.confidence,
            s.batteryTrend.value, s.batteryTrend.confidence, s.activityTrend.value, s.activityTrend.confidence,
            batteryMovedNodes = readings.batteryMoved,
            quiet = !warming && (s.activity.confidence <= 0.0 || pace < QUIET_ACTIVITY),
            warmingUp = warming,
            density = clamp01(
                (DENSITY_PACE * rateN + DENSITY_SENDERS * sendersN + DENSITY_UTIL * utilN) /
                    (1.0 - DENSITY_UTIL * untrustedUtil),
            ),
            brightness = brightness,
            tension = clamp01(
                (TENSION_PACE * rateN + TENSION_UTIL * utilN + TENSION_DARK * (1.0 - brightness)) /
                    (1.0 - TENSION_UTIL * untrustedUtil) + TENSION_FRICTION * friction,
            ),
            rotation = rotation,
            params = pins.applyTo(paramsFor(s, choice, rotation)),
            channelUse = s.channel.value,
            channelUseConfidence = s.channel.confidence,
            silence = silence.value,
            silenceConfidence = silence.confidence,
            local = local,
            friction = friction,
            burstiness = s.burstiness.value,
            burstinessConfidence = s.burstiness.confidence,
            scheduled = rhythm.scheduled,
            scheduledConfidence = rhythm.scheduledConfidence,
            backbone = relays.backbone,
            rhythm = rhythmOrNone,
        )
    }

    private fun readSignals(now: Long): MoodSignals {
        val hasPackets = packets > 0
        val heardRate = radio.perSecond(now)
        val pps = blend(rate.value, filled(firstPacketMs, now, ACTIVITY_TAU), heardRate, ACTIVITY_PHONE_SHARE)
        val x = ln(1.0 + (pps ?: 0.0) * SECONDS_PER_MINUTE)
        val confidence = maxOf(dataConfidence(now), radio.confidence(now))
        var activity = MoodSignal.NEUTRAL.value
        if (pps != null) {
            // The decayed rate climbs from zero for a few time constants after the first packet; that climb is not
            // the mesh's history, so it stays out of the range. The radio's own rate has no climb.
            val steady = if (hasPackets) settled(firstPacketMs, now, ACTIVITY_SETTLE_MS) else true
            if (steady) activityRange.observe(x, now)
            activity = activityRange.normalize(x)
        }
        val before = if (pps != null) activityTrend.record(now, x) else null
        val trend = if (before == null) {
            MoodSignal.FLAT
        } else {
            MoodSignal((activity - activityRange.normalize(before)).coerceIn(-1.0, 1.0), confidence)
        }
        val reach = relativeMean(hopsSum, hopsWeight, reachRange, now)
        val link = relativeMean(snrSum, snrWeight, snrRange, now)
        val senders = sendersSignal(now)
        readings.refresh(now)
        return MoodSignals(
            activity = MoodSignal(activity, confidence),
            activityTrend = trend,
            reach = reach,
            link = link,
            senders = senders,
            warmth = readings.warmth,
            wind = readings.wind,
            channel = readings.channel,
            pressureTrend = readings.pressureTrend,
            temperatureTrend = readings.temperatureTrend,
            batteryTrend = readings.batteryTrend,
            burstiness = bursts.read(now),
        )
    }

    /** Trust in the packet signals: ramps with packets heard, fades once the last one is hours old. */
    private fun dataConfidence(now: Long): Double {
        if (packets <= 0) return 0.0
        val sinceLast = (now - lastPacketMs).coerceAtLeast(0L) / MS_PER_SECOND
        return ramp(packets.toDouble(), FULL_CONFIDENCE_PACKETS) *
            exp(-maxOf(0.0, sinceLast - STALE_GRACE_S) / STALE_TAU_S)
    }

    /** Distinct recent senders (recounted at most every 5 s) against their own range. */
    private fun sendersSignal(now: Long): MoodSignal {
        if (sendersAt == Long.MIN_VALUE || now - sendersAt >= SENDERS_REFRESH_MS) {
            sendersAt = now
            sendersCount = activeNodes(SENDERS_WINDOW_MS)
        }
        val confidence = ramp(sendersCount.toDouble(), FULL_CONFIDENCE_NODES)
        if (sendersCount <= 0) return MoodSignal(MoodSignal.NEUTRAL.value, confidence)
        val sx = ln(1.0 + sendersCount)
        // The count fills over one window after the first packet; only a full window is the mesh's history.
        if (settled(firstPacketMs, now, SENDERS_WINDOW_MS)) sendersRange.observe(sx, now)
        return MoodSignal(sendersRange.normalize(sx), confidence)
    }

    private fun paramsFor(
        s: MoodSignals,
        choice: RotationTargets.DirectionChoice,
        rotation: RotationTarget,
    ): ParamValues {
        // A confidence-weighted mean: one fully trusted source reaches the full lean, two average, and a source that is
        // barely trusted moves it only that far.
        val leanWeight = maxOf(1.0, s.link.confidence + s.warmth.confidence)
        val leanSum = centered(s.link.value) * s.link.confidence + centered(s.warmth.value) * s.warmth.confidence
        val lean = (leanSum / leanWeight).coerceIn(-1.0, 1.0)
        val activityEff = lerp(MoodSignal.NEUTRAL.value, s.activity.value, s.activity.confidence)
        // Many senders on a calm mesh: how far relative senders run ahead of relative activity. Both sit near the
        // middle of their own ranges most of the time, so their product almost never reached the pentatonic threshold.
        val penta = s.senders.confidence * clamp01(PENTA_GAIN * (s.senders.value - activityEff))
        val gravity = ParamValues.NEUTRAL_GRAVITY + (s.link.value - MoodSignal.NEUTRAL.value) * s.link.confidence
        return ParamValues(
            rotationPeriodSeconds = rotation.targetPeriodSeconds,
            rotationDirection = rotation.direction,
            tiltDegrees = rotation.tiltDegrees,
            wobbleDegrees = rotation.wobbleDegrees,
            phraseSpeed = phraseBand.speedFor(s.activity.value, s.activity.confidence),
            modeLean = lean,
            scalePentatonicBias = penta.coerceIn(0.0, 1.0),
            drivers = driversFor(s, choice),
            directionStrength = choice.strength,
            gravity = gravity.coerceIn(0.0, 1.0),
            meanHops = decayedMean(hopsSum, hopsWeight),
            breathPeriodScale = VisualClocks.breathScale(s.activity),
            driftPeriodScale = VisualClocks.driftScale(s.activity, s.link, s.burstiness),
            anchorPeriodScale = VisualClocks.anchorScale(s.link),
            rhythm = rhythmView.freeze(),
        )
    }

    private companion object {
        const val ACTIVITY_TAU = 300.0

        /** The phone's packet pace and the radio's own heard rate share the activity evenly. */
        const val ACTIVITY_PHONE_SHARE = 0.5

        /** The least time [packetsPerMinute] counts its average as filling over. */
        const val RATE_MIN_FILL_SECONDS = 60.0
        const val FAST_TAU = 2.0
        const val SLOW_TAU = 60.0
        const val REACH_TAU = 900.0
        const val LINK_TAU = 900.0
        const val FULL_CONFIDENCE_PACKETS = 10.0
        const val STALE_GRACE_S = 6.0 * 3600
        const val STALE_TAU_S = 6.0 * 3600
        const val SENDERS_WINDOW_MS = 45L * 60_000
        const val SENDERS_REFRESH_MS = 5_000L

        /** Three activity time constants: the decayed rate is within 5 percent of steady by then. */
        const val ACTIVITY_SETTLE_MS = (3 * ACTIVITY_TAU * 1000).toLong()

        /** Senders leading activity by this much of their ranges opens the scale fully. */
        const val PENTA_GAIN = 2.0
        const val MS_PER_SECOND = 1000.0
        const val SECONDS_PER_MINUTE = 60.0

        /** Default ranges before the mesh's own history: 20 packets a minute and 30 senders read as busy. */
        const val BUSY_PACKETS_PER_MINUTE = 20.0
        const val BUSY_SENDERS = 30.0

        /** Relative pace under this reads quiet: the middle of the mesh's own 24 h range. */
        const val QUIET_ACTIVITY = 0.5

        /** Blend weights of density and tension; each set sums to 1. */
        const val DENSITY_PACE = 0.5
        const val DENSITY_SENDERS = 0.3
        const val DENSITY_UTIL = 0.2
        const val TENSION_PACE = 0.4
        const val TENSION_UTIL = 0.3
        const val TENSION_DARK = 0.3

        /** Failed deliveries add up to this much tension on top of the blend: a little friction, never the driver. */
        const val TENSION_FRICTION = 0.15

        /** Failed deliveries fade over 5 minutes; this many recent ones read about two thirds of full friction. */
        const val FRICTION_TAU = 300.0
        const val FRICTION_FAILURES = 3.0
    }
}

private const val MIN_WEIGHT = 1e-6

/** A decayed packet weight past this moves the reach and link ranges. */
private const val RANGE_MIN_WEIGHT = 0.5
private const val FULL_CONFIDENCE_WEIGHT = 3.0

/** The rotation target the signals ask for, turning the way [choice] says. */
private fun rotationFor(s: MoodSignals, choice: RotationTargets.DirectionChoice): RotationTarget {
    val tilt = RotationTargets.cappedTilt(
        RotationTargets.tiltDegrees(
            s.pressureTrend.value,
            s.pressureTrend.confidence,
            s.reach.value,
            s.reach.confidence,
        ),
    )
    return RotationTarget(
        targetPeriodSeconds = RotationTargets.periodSeconds(s.activity.value, s.activity.confidence),
        direction = choice.direction,
        tiltDegrees = tilt,
        wobbleDegrees = RotationTargets.cappedWobble(tilt, RotationTargets.wobbleDegrees(s.wind, s.senders, s.channel)),
        impulse = 0.0,
        directionStrength = choice.strength,
    )
}

/** Time since [lastPacketMs] on a log scale, 10 s (0) to 10 min (1), at [confidence]. */
private fun silenceSignal(lastPacketMs: Long, now: Long, confidence: Double): MoodSignal {
    val since = ((now - lastPacketMs).coerceAtLeast(0L) / MS_PER_SECOND_D).coerceIn(SILENCE_MIN_S, SILENCE_MAX_S)
    return MoodSignal(ln(since / SILENCE_MIN_S) / ln(SILENCE_MAX_S / SILENCE_MIN_S), confidence)
}

/** The silence signal's log span: 10 s since the last packet reads 0, 10 minutes reads 1. */
private const val SILENCE_MIN_S = 10.0
private const val SILENCE_MAX_S = 600.0
private const val MS_PER_SECOND_D = 1000.0

/** True once [settleMs] have passed since [firstMs], the first packet; false before any. */
private fun settled(firstMs: Long, now: Long, settleMs: Long): Boolean =
    firstMs != Long.MIN_VALUE && now - firstMs >= settleMs

/**
 * The phone's decayed packet rate [phone], [fill] of the way up its climb from the first packet (null before any), with
 * the radio's own heard rate [radio]: the radio's rate stands in for the part the phone's has yet to climb, and once it
 * has the phone's counts [phoneShare] of the whole. Null with neither.
 */
private fun blend(phone: Double, fill: Double?, radio: Double?, phoneShare: Double): Double? = when {
    fill == null -> radio
    radio == null -> phone
    else -> phoneShare * phone + (1.0 - phoneShare * fill) * radio
}

/** How far a decayed rate of [tauSeconds] has climbed since the first packet at [firstMs], 0..1; null before any. */
private fun filled(firstMs: Long, now: Long, tauSeconds: Double): Double? =
    if (firstMs == Long.MIN_VALUE) {
        null
    } else {
        1.0 - exp(-(now - firstMs).coerceAtLeast(0L) / MS_PER_SECOND_D / tauSeconds)
    }

/** What a connect sets: the SNR floor of the radio's preset, and which nodes have seeded reach and link. */
private class ConnectSeed {
    var snrFloor = UNKNOWN_SNR_FLOOR_DB
        private set
    private val seeded = HashSet<Long>()

    /** A reconnect seeds reach and link again only once what they held, [heldWeight], has faded. */
    fun onWarmUp(spreadFactor: Int?, heldWeight: Double) {
        snrFloor = spreadFactor?.let(::snrFloorDb) ?: UNKNOWN_SNR_FLOOR_DB
        if (heldWeight < RANGE_MIN_WEIGHT) seeded.clear()
    }

    /** True the first time [node] is offered, for the first [SEED_MAX_NODES] nodes. */
    fun take(node: Long): Boolean = seeded.size < SEED_MAX_NODES && seeded.add(node)
}

/** Nodes of the connect snapshot whose hops and SNR seed the reach and link signals. */
private const val SEED_MAX_NODES = 30

/** Without a known preset the margin is taken above SF12's floor, the lowest any preset demodulates. */
private const val UNKNOWN_SNR_FLOOR_DB = -20.0

private const val SNR_FLOOR_DB = -30.0
private const val SNR_CEILING_DB = 20.0

/** Our own node's channel utilization percent, smoothed across reports. */
private class SmoothedUtil {
    var value: Double? = null
        private set

    fun add(pct: Float?) {
        if (pct == null || !pct.isFinite()) return
        value = value?.let { it + UTIL_SMOOTHING * (pct - it) } ?: pct.toDouble()
    }
}

private const val UTIL_SMOOTHING = 0.2

/** SNR in dB above [floor], what the modem preset can demodulate: a slower preset makes the same SNR stronger. */
private fun margin(snr: Float, floor: Double): Double = snr.toDouble().coerceIn(SNR_FLOOR_DB, SNR_CEILING_DB) - floor

/** The decayed mean [sum] / [weight]; null until the weight moves the ranges. */
private fun decayedMean(sum: Decay, weight: Decay): Double? =
    if (weight.value < RANGE_MIN_WEIGHT) null else sum.value / weight.value

/** The decayed mean [sum] / [weight] against [range]; neutral while the weight is negligible. */
private fun relativeMean(sum: Decay, weight: Decay, range: RollingRange, now: Long): MoodSignal {
    val w = weight.value
    if (w < MIN_WEIGHT) return MoodSignal.NEUTRAL
    val mean = sum.value / w
    if (w >= RANGE_MIN_WEIGHT) range.observe(mean, now)
    return MoodSignal(range.normalize(mean), ramp(w, FULL_CONFIDENCE_WEIGHT))
}

/** Log activity stamped once a minute in a ring, so the value about [TREND_MINUTES] back can be read. */
private class ActivityTrend {
    private val x = DoubleArray(TREND_SLOTS)
    private val stamp = LongArray(TREND_SLOTS) { Long.MIN_VALUE }

    /**
     * Stores [value] for the minute of [now] and returns the one stored [TREND_MINUTES] to [TREND_MINUTES] plus
     * [TREND_SLACK] minutes back, nearest first; null when none was.
     */
    fun record(now: Long, value: Double): Double? {
        val m = now.floorDiv(MS_PER_MINUTE)
        val slot = m.mod(TREND_SLOTS)
        x[slot] = value
        stamp[slot] = m
        for (back in TREND_MINUTES..TREND_MINUTES + TREND_SLACK) {
            val s = (m - back).mod(TREND_SLOTS)
            if (stamp[s] == m - back) return x[s]
        }
        return null
    }

    private companion object {
        const val MS_PER_MINUTE = 60_000L
        const val TREND_SLOTS = 40
        const val TREND_MINUTES = 30
        const val TREND_SLACK = 5
    }
}

/** The phrase tempo bands, slowest first: the only speeds the phrase speed takes, driven or pinned. */
internal val PHRASE_SPEED_BANDS = doubleArrayOf(0.5, 0.75, 1.0, 1.5)

/** Hysteretic tempo band so a value on a threshold does not flicker; neutral 1.0 until activity is trusted. */
private class PhraseBand {
    private var band = NEUTRAL_BAND

    fun speedFor(activity: Double, confidence: Double): Double {
        if (confidence < TRUSTED_CONFIDENCE) {
            band = NEUTRAL_BAND
        } else {
            while (band < BAND_EDGES.size && activity > BAND_EDGES[band] + BAND_HYST) band++
            while (band > 0 && activity < BAND_EDGES[band - 1] - BAND_HYST) band--
        }
        return PHRASE_SPEED_BANDS[band]
    }

    private companion object {
        val BAND_EDGES = doubleArrayOf(0.2, 0.45, 0.75)
        const val BAND_HYST = 0.04

        /** The band whose speed is 1.0. */
        const val NEUTRAL_BAND = 2
    }
}
