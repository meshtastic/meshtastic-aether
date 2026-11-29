package org.meshtastic.aether.mood

import org.meshtastic.aether.mesh.MeshEvent

/**
 * The signals only our own node's LocalStats carry: [interference] from the noise floor and the share of packets
 * received bad, [duplication] the share of received packets that were rebroadcast copies, and [online] the share of
 * the node database heard lately. Each is 0..1 with a confidence; a broker never sends LocalStats, so over MQTT every
 * confidence is 0 and each value sits at its neutral.
 */
data class LocalSignals(
    val interference: Double = MoodSignal.NEUTRAL.value,
    val interferenceConfidence: Double = 0.0,
    val duplication: Double = MoodSignal.NEUTRAL.value,
    val duplicationConfidence: Double = 0.0,
    val online: Double = MoodSignal.NEUTRAL.value,
    val onlineConfidence: Double = 0.0,
) {
    companion object {
        val NEUTRAL = LocalSignals()
    }
}

/**
 * Folds [MeshEvent.Stats] into [LocalSignals]. The counters are cumulative since boot, so the shares come from the
 * change between two reports; a report whose uptime or counters went backwards is a reboot and only starts a new
 * baseline. Shares are smoothed across reports, and a report older than [FRESH_MS] is no longer trusted.
 */
internal class LocalStatsReader {
    private var last: MeshEvent.Stats? = null
    private var lastAt = Long.MIN_VALUE
    private var noise: Double? = null
    private var badShare: Double? = null
    private var dupeShare: Double? = null
    private var online: Double? = null

    fun onStats(e: MeshEvent.Stats) {
        lastAt = e.atMillis
        e.noiseFloorDbm?.let { noise = clamp01((it - NOISE_QUIET_DBM) / (NOISE_LOUD_DBM - NOISE_QUIET_DBM)) }
        val total = e.numTotal
        val on = e.numOnline
        if (total != null && on != null && total > 0) online = clamp01(on.toDouble() / total)
        val prev = last
        last = e
        if (prev == null || rebooted(prev, e)) return
        val dTotal = delta(prev.rxTotal, e.rxTotal) ?: return
        delta(prev.rxDupe, e.rxDupe)?.let { d ->
            if (dTotal >= MIN_PACKETS) dupeShare = smooth(dupeShare, clamp01(d.toDouble() / dTotal))
        }
        delta(prev.rxBad, e.rxBad)?.let { d ->
            val heard = dTotal + d
            if (heard >= MIN_PACKETS) badShare = smooth(badShare, clamp01(d.toDouble() / heard))
        }
    }

    fun read(now: Long): LocalSignals {
        if (lastAt == Long.MIN_VALUE || now - lastAt > FRESH_MS) return LocalSignals.NEUTRAL
        val n = noise
        val b = badShare
        val interference = when {
            n != null && b != null -> MoodSignal((n + b) / 2, 1.0)
            n != null -> MoodSignal(n, 1.0)
            b != null -> MoodSignal(b, 1.0)
            else -> MoodSignal.NEUTRAL
        }
        val d = dupeShare
        val o = online
        return LocalSignals(
            interference = interference.value,
            interferenceConfidence = interference.confidence,
            duplication = d ?: MoodSignal.NEUTRAL.value,
            duplicationConfidence = if (d != null) 1.0 else 0.0,
            online = o ?: MoodSignal.NEUTRAL.value,
            onlineConfidence = if (o != null) 1.0 else 0.0,
        )
    }

    private fun rebooted(prev: MeshEvent.Stats, e: MeshEvent.Stats): Boolean {
        val a = prev.uptimeSeconds
        val b = e.uptimeSeconds
        return a != null && b != null && b < a
    }

    /** The counter's change, or null when either report lacks it or it went backwards. */
    private fun delta(a: Long?, b: Long?): Long? = if (a == null || b == null || b < a) null else b - a

    private fun smooth(prev: Double?, x: Double): Double = prev?.let { it + SMOOTHING * (x - it) } ?: x

    private companion object {
        /** A noise floor at -120 dBm reads quiet and at -90 dBm fully loud. */
        const val NOISE_QUIET_DBM = -120.0
        const val NOISE_LOUD_DBM = -90.0

        /** Fewer packets than this between two reports say too little about a share. */
        const val MIN_PACKETS = 5L
        const val SMOOTHING = 0.3

        /** LocalStats come with each device telemetry report; two hours without one is stale. */
        const val FRESH_MS = 2 * 3_600_000L
    }
}
