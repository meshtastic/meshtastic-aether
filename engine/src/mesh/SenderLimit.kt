package org.meshtastic.aether.mesh

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min

/**
 * Keeps one chatty node from taking over the sound and the scene. Each sender has a bucket of [burst] packets that
 * refills one packet every [refillMillis]; a packet heard with the bucket empty is marked
 * [MeshEvent.PacketHeard.limited], so it still counts toward the mood and the stats but is neither played nor drawn.
 * Each limited packet adds a strike that halves every [strikeHalfLifeMillis], and strikes stretch the refill by
 * [STRIKE_STRETCH] each, up to [MAX_STRETCH] times, so a node that keeps flooding is held back harder than one that
 * bursts once. A sender heard no faster than one packet per [refillMillis] is never limited.
 *
 * Not thread-safe: one collector feeds it.
 */
class SenderLimit(
    private val burst: Double = BURST,
    private val refillMillis: Long = REFILL_MILLIS,
    private val strikeHalfLifeMillis: Long = STRIKE_HALF_LIFE_MILLIS,
    private val capacity: Int = CAPACITY,
) {
    private class Sender(var tokens: Double, var strikes: Double, var at: Long, var limited: Int)

    /** Senders by node number, least recently heard first. */
    private val senders = LinkedHashMap<Long, Sender>()

    /** Packets limited this session, across every sender. */
    var limitedTotal: Long = 0
        private set

    /**
     * [e] as the player and the scene should take it: a [MeshEvent.PacketHeard] over its sender's rate comes back
     * marked limited, and a [MeshEvent.NodeGone] forgets its node. [elapsedMillis] is from a monotonic clock.
     */
    fun pass(e: MeshEvent, elapsedMillis: Long): MeshEvent = when (e) {
        is MeshEvent.PacketHeard -> if (take(e.from, elapsedMillis)) e else e.copy(limited = true)
        is MeshEvent.NodeGone -> e.also { senders.remove(e.node) }
        else -> e
    }

    /** Whether [node] may sound now, spending one packet from its bucket when it may. */
    private fun take(node: Long, elapsedMillis: Long): Boolean {
        val s = senders.remove(node)?.also { refill(it, elapsedMillis) } ?: Sender(burst, 0.0, elapsedMillis, 0)
        senders[node] = s
        if (senders.size > capacity) senders.remove(senders.keys.first())
        if (s.tokens >= 1.0) {
            s.tokens -= 1.0
            return true
        }
        s.strikes += 1.0
        s.limited++
        limitedTotal++
        return false
    }

    private fun refill(s: Sender, elapsedMillis: Long) {
        val since = (elapsedMillis - s.at).coerceAtLeast(0L).toDouble()
        s.at = elapsedMillis
        // The refill runs at the stretch the strikes had at the start of the gap: the slower rate, so a flood never
        // earns back more than it is owed.
        val interval = refillMillis * (1.0 + min(s.strikes * STRIKE_STRETCH, MAX_STRETCH - 1.0))
        s.tokens = min(burst, s.tokens + since / interval)
        s.strikes *= exp(-since * ln(2.0) / strikeHalfLifeMillis)
    }

    /** How many of [node]'s packets have been limited since it was last forgotten. */
    fun limitedOf(node: Long): Int = senders[node]?.limited ?: 0

    /** The senders limited at least once, most limited first, at most [n]. */
    fun mostLimited(n: Int): List<LimitedSender> = senders.entries
        .filter { it.value.limited > 0 }
        .sortedByDescending { it.value.limited }
        .take(n)
        .map { LimitedSender(it.key, it.value.limited) }

    companion object {
        /** Packets a sender may send back to back: a position, telemetry and node info together, with room for one. */
        const val BURST = 4.0

        /** One packet back every 20 s: faster than any default broadcast interval, so ordinary nodes never wait. */
        const val REFILL_MILLIS = 20_000L

        /** Strikes halve every 10 min, so a node that stops flooding is back to normal within the hour. */
        const val STRIKE_HALF_LIFE_MILLIS = 10 * 60_000L

        /** Each standing strike stretches the refill interval by a tenth. */
        const val STRIKE_STRETCH = 0.1

        /** The refill interval stretches to at most four times its base: one packet back every 80 s. */
        const val MAX_STRETCH = 4.0

        /** Senders remembered; past this the least recently heard is forgotten and starts afresh. */
        const val CAPACITY = 4096
    }
}

/** A sender and how many of its packets have been limited this session. */
data class LimitedSender(val node: Long, val limited: Int)
