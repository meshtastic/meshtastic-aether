package org.meshtastic.aether.mood

/**
 * Counts which relay byte forwarded each packet over the last 45 minutes (nine 5 minute buckets) and names the top
 * [TOP] relayers by their share of the relayed packets. A byte names a node only when exactly one known node has that
 * low byte; an ambiguous byte is never named. Counting allocates nothing; [refresh] walks the 256 bytes. A relayer is
 * the leader once it has held first place with [LEADER_MIN_SHARE] for [LEADER_HOLD_MS], and [leaderChanges] counts each
 * time that changes hands. Real meshes are concentrated (one relayer often carries about 70 percent), so [backbone]
 * counts the relayers present, not their share. Single-threaded.
 */
class RelayTally {
    private val counts = IntArray(BUCKETS * BYTES)
    private var bucket = Long.MIN_VALUE
    private var total = 0
    private val top = LongArray(TOP)
    private val topShare = DoubleArray(TOP)
    private val topCount = IntArray(TOP)
    private var leader = 0L
    private var candidate = 0L
    private var candidateSince = 0L

    /** Relayed packets in the window. */
    val relayed: Int get() = total

    /** Trust in the shares: ramps with the relayed packets in the window. */
    val confidence: Double get() = ramp(total.toDouble(), FULL_CONFIDENCE_RELAYED)

    /** How many times the leading relayer changed, not counting the first. */
    var leaderChanges = 0
        private set

    /** 0..1: how many of the [TOP] relayers carry [PRESENT_SHARE] of the relayed packets, as far as trusted. */
    val backbone: Double
        get() {
            var present = 0
            for (s in topShare) if (s >= PRESENT_SHARE) present++
            return present.toDouble() / TOP * confidence
        }

    /** How many top relayers are named, and the [i]th of them with its share. */
    internal val named: Int
        get() {
            var n = 0
            while (n < TOP && top[n] != 0L) n++
            return n
        }

    internal fun topNode(i: Int): Long = top[i]

    internal fun topShare(i: Int): Double = topShare[i]

    fun share(node: Long): Double {
        var found = 0.0
        if (node != 0L) for (i in 0 until TOP) if (top[i] == node) found = topShare[i]
        return found
    }

    fun onRelay(relayByte: Int, atMillis: Long) {
        if (relayByte <= 0 || relayByte >= BYTES) return
        rotate(atMillis)
        counts[(bucket % BUCKETS).toInt() * BYTES + relayByte]++
        total++
    }

    /** Names the top relayers among [known] nodes as of [nowMillis]. */
    fun refresh(nowMillis: Long, known: Collection<Long>) {
        rotate(nowMillis)
        top.fill(0L)
        topShare.fill(0.0)
        topCount.fill(0)
        if (total <= 0) return
        for (b in 1 until BYTES) {
            var n = 0
            for (k in 0 until BUCKETS) n += counts[k * BYTES + b]
            if (n <= topCount[TOP - 1]) continue
            val node = nodeOf(b, known)
            if (node != 0L) insert(node, n)
        }
        for (i in 0 until TOP) topShare[i] = topCount[i].toDouble() / total
        track(nowMillis)
    }

    private fun insert(node: Long, n: Int) {
        var i = TOP - 1
        while (i > 0 && topCount[i - 1] < n) {
            top[i] = top[i - 1]
            topCount[i] = topCount[i - 1]
            i--
        }
        top[i] = node
        topCount[i] = n
    }

    private fun track(nowMillis: Long) {
        val first = if (topShare[0] >= LEADER_MIN_SHARE && confidence >= LEADER_MIN_CONFIDENCE) top[0] else 0L
        if (first == 0L || first == leader) {
            candidate = 0L
        } else if (first != candidate) {
            candidate = first
            candidateSince = nowMillis
        } else if (nowMillis - candidateSince >= LEADER_HOLD_MS) {
            if (leader != 0L) leaderChanges++
            leader = first
            candidate = 0L
        }
    }

    private fun nodeOf(relayByte: Int, known: Collection<Long>): Long {
        var found = 0L
        for (n in known) {
            if ((n and BYTE_MASK).toInt() != relayByte) continue
            if (found != 0L) return 0L
            found = n
        }
        return found
    }

    private fun rotate(atMillis: Long) {
        val now = atMillis.floorDiv(BUCKET_MS)
        if (bucket == Long.MIN_VALUE) bucket = now
        if (now <= bucket) return
        val steps = minOf(now - bucket, BUCKETS.toLong()).toInt()
        for (s in 1..steps) {
            val k = ((bucket + s) % BUCKETS).toInt()
            for (b in 0 until BYTES) {
                total -= counts[k * BYTES + b]
                counts[k * BYTES + b] = 0
            }
        }
        bucket = now
    }

    companion object {
        const val TOP = 3
        const val BUCKETS = 9
        const val BUCKET_MS = 5L * 60_000
        private const val BYTES = 256
        private const val BYTE_MASK = 0xFFL
        private const val FULL_CONFIDENCE_RELAYED = 20.0
        private const val LEADER_MIN_SHARE = 0.2
        private const val PRESENT_SHARE = 0.1

        /** A new first place must hold this long before it is the leader, so one burst cannot flip it. */
        const val LEADER_HOLD_MS = 10L * 60_000
        private const val LEADER_MIN_CONFIDENCE = 0.5
    }
}
