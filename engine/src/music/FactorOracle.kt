package org.meshtastic.aether.music

/** One symbolic mesh-music event recorded by [FactorOracle] for later recombination. */
data class OracleEvent(
    val role: Int,
    val band: Int,
    val voice: Voice,
    val gapSeconds: Double,
    val node: Long,
) {
    /** Context symbol used to link matching harmonic/timbral moments across history. */
    fun symbol(): Int = role * SYMBOL_STRIDE + voice.ordinal

    private companion object {
        const val SYMBOL_STRIDE = 32
    }
}

/**
 * Bounded incremental Factor Oracle (Assayag and Dubnov 2004): indexes repeated musical contexts in linear time so
 * quiet passages can recombine recent mesh phrasing into coherent, non-repeating variations instead of looping one
 * short fragment. Memory is bounded by [maxStates]; when full, the newest half of the history is kept and re-indexed.
 */
class FactorOracle(private val maxStates: Int = DEFAULT_MAX_STATES) {
    private val events = ArrayList<OracleEvent>()
    private val transitions = ArrayList<HashMap<Int, Int>>()
    private val suffix = ArrayList<Int>()
    private var cursor = 0

    init {
        reset()
    }

    val size: Int get() = events.size

    fun clear() = reset()

    private fun reset() {
        events.clear()
        transitions.clear()
        suffix.clear()
        transitions += HashMap()
        suffix += -1
        cursor = 0
    }

    /** Appends [event] and updates forward transitions and suffix links. */
    fun add(event: OracleEvent) {
        if (events.size >= maxStates) compact()
        append(event)
    }

    /**
     * Walks one step forward through the oracle, jumping via a suffix link with probability [jumpChance] whenever one
     * exists so playback recombines shared musical contexts. Returns null when empty.
     */
    fun next(rng: Rng, jumpChance: Double = DEFAULT_JUMP_CHANCE): OracleEvent? {
        if (events.isEmpty()) return null
        if (cursor >= events.size) cursor = rng.nextInt(events.size)
        val link = suffix[cursor]
        val from = if (link >= 0 && rng.nextDouble() < jumpChance) link else cursor
        val idx = if (from < events.size) from else 0
        cursor = idx + 1
        return events[idx]
    }

    /** Returns up to [count] consecutive oracle-walked events for a phrase. */
    fun phrase(count: Int, rng: Rng, jumpChance: Double = DEFAULT_JUMP_CHANCE): List<OracleEvent> {
        if (events.isEmpty() || count <= 0) return emptyList()
        val out = ArrayList<OracleEvent>(count)
        repeat(count) { next(rng, jumpChance)?.let(out::add) }
        return out
    }

    private fun append(event: OracleEvent) {
        val m = events.size
        val sym = event.symbol()
        events += event
        transitions += HashMap()
        transitions[m][sym] = m + 1
        var k = suffix[m]
        while (k >= 0 && sym !in transitions[k]) {
            transitions[k][sym] = m + 1
            k = suffix[k]
        }
        val s = if (k < 0) 0 else transitions[k][sym] ?: 0
        suffix += s
    }

    private fun compact() {
        val keep = events.subList(events.size / 2, events.size).toList()
        reset()
        for (e in keep) append(e)
        cursor = cursor.coerceIn(0, events.size)
    }

    companion object {
        const val DEFAULT_MAX_STATES = 96
        const val DEFAULT_JUMP_CHANCE = 0.35
    }
}
