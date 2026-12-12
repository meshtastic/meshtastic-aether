package org.meshtastic.aether.mood

import org.meshtastic.aether.mesh.MeshEvent

/**
 * What our own radio hears, in unique packets a second, from LocalStats: the mean since boot at the first report, then
 * the change between reports. The counters count every copy a relay repeats, so the duplicates come off. A report whose
 * uptime or counters went backwards is a reboot and re-seeds from the new mean since boot.
 */
internal class RadioRate {
    private var lastUptime = Long.MIN_VALUE
    private var lastUnique = 0L
    private var rate: Double? = null
    private var coverageSeconds = 0.0
    private var at = Long.MIN_VALUE

    fun onStats(e: MeshEvent.Stats) {
        val up = e.uptimeSeconds
        val rx = e.rxTotal
        if (up == null || rx == null) return
        val unique = (rx - (e.rxDupe ?: 0L)).coerceAtLeast(0L)
        val continued = lastUptime != Long.MIN_VALUE && up >= lastUptime && unique >= lastUnique
        if (continued && up - lastUptime < MIN_DELTA_SECONDS) return
        if (continued) {
            val seconds = (up - lastUptime).toDouble()
            measure((unique - lastUnique).toDouble(), seconds, coverageSeconds + seconds, e.atMillis)
        } else if (up > 0) {
            measure(unique.toDouble(), up.toDouble(), up.toDouble(), e.atMillis)
        } else {
            rate = null
            coverageSeconds = 0.0
        }
        lastUptime = up
        lastUnique = unique
    }

    private fun measure(packets: Double, seconds: Double, covered: Double, atMillis: Long) {
        rate = packets / seconds
        coverageSeconds = covered
        at = atMillis
    }

    /** Unique packets a second the radio heard, null with no report or a stale one. */
    fun perSecond(now: Long): Double? = if (fresh(now)) rate else null

    /** Rises with the uptime the reports have covered since boot. */
    fun confidence(now: Long): Double = if (fresh(now)) ramp(coverageSeconds, FULL_COVERAGE_SECONDS) else 0.0

    private fun fresh(now: Long) = rate != null && now - at <= FRESH_MS

    private companion object {
        /** Two reports closer than this say too little about a rate. */
        const val MIN_DELTA_SECONDS = 10L
        const val FULL_COVERAGE_SECONDS = 1800.0
        const val FRESH_MS = 2 * 3_600_000L
    }
}
