package org.meshtastic.aether.mesh

/**
 * Holds a broker's firehose to the size of a busy local mesh: at most [capacity] nodes, the first heard, and at most
 * [packetsPerSecond] heard packets a second, with bursts up to [burst]. A node is let go, with a `NodeGone`, once it
 * has been silent [idleMillis] and a new node needs its place; until then a new node's events are dropped, and the
 * latest `NodeSeen` for it is kept so its name and position arrive with it when it is let in. The scene lays out
 * every orb, so a whole region's thousands of nodes would stall it.
 *
 * Not thread-safe: one collector feeds it.
 */
internal class NodeWindow(
    private val capacity: Int = NODE_CAPACITY,
    private val idleMillis: Long = IDLE_MILLIS,
    private val packetsPerSecond: Double = PACKETS_PER_SECOND,
    private val burst: Double = BURST,
) {
    /** Members by node number, valued by when each was last heard. */
    private val members = LinkedHashMap<Long, Long>()

    /** The latest NodeSeen of nodes waiting outside, at most [WAITING]; the oldest is forgotten. */
    private val waiting = LinkedHashMap<Long, MeshEvent.NodeSeen>()

    /** The latest NodeSeen of each member, kept so a member let go goes back to [waiting] with its name and place. */
    private val announced = HashMap<Long, MeshEvent.NodeSeen>()

    private var tokens = burst
    private var refilledAt = Long.MIN_VALUE

    /** The events to pass on for [e]: none, [e] itself, or [e] after the evictions and announcement that admit it. */
    fun admit(e: MeshEvent, nowMillis: Long): List<MeshEvent> = when (e) {
        is MeshEvent.PacketHeard -> {
            // A member heard is not idle, even when the rate limit drops the packet.
            if (e.from in members) members[e.from] = nowMillis
            if (hasRoom(e.from, nowMillis) && takeToken(nowMillis)) gate(e.from, e, nowMillis) else emptyList()
        }
        is MeshEvent.NodeSeen -> seen(e)
        is MeshEvent.Environment -> gate(e.node, e, nowMillis)
        is MeshEvent.Health -> gate(e.node, e, nowMillis)
        is MeshEvent.Neighbors -> neighbors(e)
        is MeshEvent.Route -> if (e.nodes.all { it in members }) listOf(e) else emptyList()
        else -> listOf(e)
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
        return if (e.node in members && kept.isNotEmpty()) listOf(e.copy(neighbors = kept)) else emptyList()
    }

    /**
     * [e] from [node], with any eviction and the node's announcement ahead of it; empty while the window is full and
     * no member is idle.
     */
    private fun gate(node: Long, e: MeshEvent, nowMillis: Long): List<MeshEvent> {
        val known = node in members
        // The key, not the entry: an entry may not be read once its map has changed.
        val idle = if (known || members.size < capacity) null else idlest(nowMillis)
        val admitted = known || members.size < capacity || idle != null
        val out = ArrayList<MeshEvent>()
        if (idle != null) {
            members.remove(idle)
            announced.remove(idle)?.let(::wait)
            out += MeshEvent.NodeGone(idle, nowMillis)
        }
        if (admitted) {
            members[node] = nowMillis
            if (!known) {
                waiting.remove(node)?.let {
                    announced[node] = it
                    out += it.copy(firstThisSession = true, atMillis = nowMillis)
                }
            }
            out += e
        }
        return out
    }

    /** The member silent longest, when it has been silent at least [idleMillis]. */
    private fun idlest(nowMillis: Long): Long? =
        members.entries.minByOrNull { it.value }?.takeIf { nowMillis - it.value >= idleMillis }?.key

    /** Whether [node] is a member or could become one now. */
    private fun hasRoom(node: Long, nowMillis: Long): Boolean =
        node in members || members.size < capacity || idlest(nowMillis) != null

    private fun takeToken(nowMillis: Long): Boolean {
        if (refilledAt != Long.MIN_VALUE) {
            tokens = minOf(burst, tokens + (nowMillis - refilledAt) * packetsPerSecond / MILLIS_PER_SECOND)
        }
        refilledAt = nowMillis
        if (tokens < 1.0) return false
        tokens -= 1.0
        return true
    }

    internal companion object {
        /** A busy local mesh; the scene lays out each orb, and a few thousand stall it. */
        const val NODE_CAPACITY = 200

        /** How long a member may stay silent before a new node may take its place. */
        const val IDLE_MILLIS = 15 * 60_000L

        /** Several times a busy local mesh's rate, under the composer's ornament caps. */
        const val PACKETS_PER_SECOND = 4.0
        const val BURST = 12.0

        const val WAITING = 4096
        private const val MILLIS_PER_SECOND = 1000.0
    }
}
