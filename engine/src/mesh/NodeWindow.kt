package org.meshtastic.aether.mesh

/**
 * Holds a broker's firehose to what the scene can draw: at most [capacity] nodes, the first heard, read again for each
 * new node, and at most [packetsPerSecond] heard packets a second, with bursts up to [burst]. A node is let go, with a
 * `NodeGone`, once it has been silent [idleMillis] and a new node needs its place; until then a new node's events are
 * dropped, and the latest `NodeSeen` for it is kept so its name and position arrive with it when it is let in. A
 * capacity that shrinks lets no active member go. Members leave at most [leavesPerSecond] a second, whether to make
 * room for a new node or because the allowance shrank, so a backlog of new talkers or a smaller allowance thins the
 * scene through turnover instead of emptying most of it at once.
 *
 * Not thread-safe: one collector feeds it.
 */
internal class NodeWindow(
    private val capacity: () -> Int = { NodeAllowance.nodes },
    private val idleMillis: Long = IDLE_MILLIS,
    private val packetsPerSecond: Double = PACKETS_PER_SECOND,
    private val burst: Double = BURST,
    private val leavesPerSecond: Double = LEAVES_PER_SECOND,
) {
    /** Members by node number, valued by when each was last heard. */
    private val members = LinkedHashMap<Long, Long>()

    /** The latest NodeSeen of nodes waiting outside, at most [WAITING]; the oldest is forgotten. */
    private val waiting = LinkedHashMap<Long, MeshEvent.NodeSeen>()

    /** The latest NodeSeen of each member, kept so a member let go goes back to [waiting] with its name and place. */
    private val announced = HashMap<Long, MeshEvent.NodeSeen>()

    /** A window of a fixed size. */
    constructor(capacity: Int, idleMillis: Long, packetsPerSecond: Double, burst: Double) :
        this({ capacity }, idleMillis, packetsPerSecond, burst)

    private val packets = TokenBucket(packetsPerSecond, burst)
    private val leaves = TokenBucket(leavesPerSecond, leavesPerSecond)

    /**
     * The events to pass on for [e]: none, [e] itself, or [e] after the evictions and announcement that admit it.
     * [nowMillis] stamps the events this adds; [elapsedMillis], from a monotonic clock, paces the rate limit and
     * decides who is idle, so a wall-clock step neither stalls packets nor evicts an active member.
     */
    fun admit(e: MeshEvent, nowMillis: Long, elapsedMillis: Long = nowMillis): List<MeshEvent> = when (e) {
        is MeshEvent.PacketHeard -> admitHeard(e, nowMillis, elapsedMillis)
        is MeshEvent.NodeSeen -> seen(e)
        // Telemetry rides on a packet, which admits its sender first; a sender whose packet was dropped stays out.
        is MeshEvent.Environment -> if (e.node in members) listOf(e) else emptyList()
        is MeshEvent.Health -> if (e.node in members) listOf(e) else emptyList()
        is MeshEvent.Neighbors -> neighbors(e)
        is MeshEvent.Route -> if (e.nodes.all { it in members }) listOf(e) else emptyList()
        is MeshEvent.Hearing -> if (e.from in members && e.by in members) listOf(e) else emptyList()
        else -> listOf(e)
    }

    private fun admitHeard(e: MeshEvent.PacketHeard, nowMillis: Long, elapsedMillis: Long): List<MeshEvent> {
        // A member heard is not idle, even when the rate limit drops the packet.
        if (e.from in members) {
            members.touch(e.from, elapsedMillis)
        } else {
            // Keep active waiting nodes fresh in LRU order so their stored metadata is not evicted.
            waiting.remove(e.from)?.let { waiting[e.from] = it }
        }
        val shed = shedExcessIdle(nowMillis, elapsedMillis)
        val admitted = if (hasRoom(e.from, elapsedMillis) && packets.take(elapsedMillis)) {
            gate(e.from, e, nowMillis, elapsedMillis)
        } else {
            emptyList()
        }
        return if (shed.isEmpty()) admitted else shed + admitted
    }

    /**
     * Drops idle members above the current capacity, within the leave rate, so a shrinking allowance reduces the
     * window as nodes go silent without a mass exit when it drops far at once.
     */
    private fun shedExcessIdle(nowMillis: Long, elapsedMillis: Long): List<MeshEvent> {
        val cap = capacity()
        if (members.size <= cap) return emptyList()
        var out: ArrayList<MeshEvent>? = null
        while (members.size > cap && leaves.has(elapsedMillis)) {
            val idle = idlest(elapsedMillis) ?: break
            members.remove(idle)
            announced.remove(idle)?.let(::wait)
            leaves.spend()
            (out ?: ArrayList<MeshEvent>().also { out = it }) += MeshEvent.NodeGone(idle, nowMillis)
        }
        return out ?: emptyList()
    }

    /**
     * A member's NodeSeen passes; anyone else's waits until the node is heard. That holds for map reports too: a node
     * that only reports itself makes no sound, and a region's map reports alone would fill the window with silent orbs.
     */
    private fun seen(e: MeshEvent.NodeSeen): List<MeshEvent> {
        if (e.node in members) {
            announced[e.node] = e
            return listOf(e)
        }
        wait(e)
        return emptyList()
    }

    private fun wait(e: MeshEvent.NodeSeen) {
        waiting.remove(e.node)
        waiting[e.node] = e
        if (waiting.size > WAITING) waiting.remove(waiting.keys.first())
    }

    private fun neighbors(e: MeshEvent.Neighbors): List<MeshEvent> {
        val kept = e.neighbors.filter { it in members }
        if (e.node !in members || kept.isEmpty()) return emptyList()
        return listOf(e.copy(neighbors = kept, snrDb = e.snrDb.filterKeys { it in members }))
    }

    /**
     * [e] from [node], with any eviction and the node's announcement ahead of it; empty while the window is full and
     * no member is idle.
     */
    private fun gate(node: Long, e: MeshEvent, nowMillis: Long, elapsedMillis: Long): List<MeshEvent> {
        val known = node in members
        val cap = capacity()
        val room = members.size < cap
        // An eviction spends a leave, so none happens once this second's leaves are spent.
        val idle = when {
            known || room || members.size > cap -> null
            else -> idlest(elapsedMillis)?.takeIf { leaves.has(elapsedMillis) }
        }
        val admitted = known || room || idle != null
        if (!admitted) return emptyList()
        // Taken before the idle member goes back to waiting, which could push this announcement out.
        val announcement = if (known) null else waiting.remove(node)
        val out = ArrayList<MeshEvent>()
        if (idle != null) {
            leaves.spend()
            members.remove(idle)
            announced.remove(idle)?.let(::wait)
            out += MeshEvent.NodeGone(idle, nowMillis)
        }
        members.touch(node, elapsedMillis)
        announcement?.let {
            announced[node] = it
            out += it.copy(firstThisSession = true, atMillis = nowMillis)
        }
        out += e
        return out
    }

    /** The member silent longest, when it has been silent at least [idleMillis]. */
    private fun idlest(elapsedMillis: Long): Long? =
        members.entries.firstOrNull()?.takeIf { elapsedMillis - it.value >= idleMillis }?.key

    /** Whether [node] is a member or could become one now. */
    private fun hasRoom(node: Long, elapsedMillis: Long): Boolean {
        if (node in members) return true
        val cap = capacity()
        return members.size < cap || (members.size == cap && idlest(elapsedMillis) != null && leaves.has(elapsedMillis))
    }

    internal companion object {
        /** How long a member may stay silent before a new node may take its place. */
        const val IDLE_MILLIS = 2 * 60_000L

        /**
         * A region's rate, well past a local mesh's: past the composer's thinning rate it
         * plays a sample of the packets and every text, its ornament slots cap the voices, and the scene's pulses and
         * ripples are capped too, so more packets thicken the texture without crowding it. The limit only guards the
         * decoder and the event channel against a flood.
         */
        const val PACKETS_PER_SECOND = 100.0
        const val BURST = 200.0

        /**
         * How many members a second may leave, to make room or because the allowance dropped: a few times the one or
         * two a second a busy region turns over on its own, so a burst of a thousand takes minutes, not seconds.
         */
        const val LEAVES_PER_SECOND = 5.0

        const val WAITING = 4096
    }
}

private fun LinkedHashMap<Long, Long>.touch(node: Long, elapsedMillis: Long) {
    remove(node)
    put(node, elapsedMillis)
}

/** [rate] tokens a second up to [capacity], refilled from a monotonic clock in milliseconds; starts full. */
private class TokenBucket(private val rate: Double, private val capacity: Double) {
    private var tokens = capacity
    private var refilledAt = Long.MIN_VALUE

    /** Whether a whole token is there at [elapsedMillis], after refilling for the time since last asked. */
    fun has(elapsedMillis: Long): Boolean {
        if (refilledAt != Long.MIN_VALUE) {
            val since = (elapsedMillis - refilledAt).coerceAtLeast(0)
            tokens = minOf(capacity, tokens + since * rate / MILLIS_PER_SECOND)
        }
        refilledAt = elapsedMillis
        return tokens >= 1.0
    }

    fun spend() {
        tokens -= 1.0
    }

    fun take(elapsedMillis: Long): Boolean = has(elapsedMillis).also { if (it) spend() }

    private companion object {
        const val MILLIS_PER_SECOND = 1000.0
    }
}
