package org.meshtastic.aether.mesh

/**
 * A tally of what the mesh actually reports: the distinct nodes per telemetry field, the role and hardware mix of the
 * nodes known, and whether our own node ever delivered LocalStats. Feed it every event; [describe] is the hourly log
 * line.
 */
class Coverage {
    private val known = HashSet<Long>()
    private val roleOf = HashMap<Long, String>()
    private val hardwareOf = HashMap<Long, String>()
    private val temp = HashSet<Long>()
    private val hum = HashSet<Long>()
    private val press = HashSet<Long>()
    private val lux = HashSet<Long>()
    private val wind = HashSet<Long>()
    private val batt = HashSet<Long>()
    private val volt = HashSet<Long>()
    private val chutil = HashSet<Long>()
    private var stats = false

    fun add(e: MeshEvent) {
        when (e) {
            is MeshEvent.NodeSeen -> {
                known += e.node
                e.role?.let { roleOf[e.node] = it }
                e.hardware?.let { hardwareOf[e.node] = it }
            }

            is MeshEvent.NodeGone -> {
                known -= e.node
                roleOf -= e.node
                hardwareOf -= e.node
                temp -= e.node
                hum -= e.node
                press -= e.node
                lux -= e.node
                wind -= e.node
                batt -= e.node
                volt -= e.node
                chutil -= e.node
            }

            is MeshEvent.Environment -> addEnvironment(e)

            is MeshEvent.Health -> addHealth(e)

            is MeshEvent.Stats -> stats = true

            else -> Unit
        }
    }

    private fun addEnvironment(e: MeshEvent.Environment) {
        if (e.temperatureC != null) temp += e.node
        if (e.humidityPct != null) hum += e.node
        if (e.pressureHpa != null) press += e.node
        if (e.lux != null) lux += e.node
        if ((e.windMps ?: e.windGustMps ?: e.windLullMps ?: e.windDirectionDeg) != null) wind += e.node
    }

    private fun addHealth(e: MeshEvent.Health) {
        if (e.batteryPct != null) batt += e.node
        if (e.voltage != null) volt += e.node
        if (e.channelUtilPct != null) chutil += e.node
    }

    /** One stable line: counts, then the five most common roles and hardware models (ties by name). */
    fun describe(): String =
        "coverage nodes=${known.size} temp=${temp.size} hum=${hum.size} press=${press.size} lux=${lux.size} " +
            "wind=${wind.size} batt=${batt.size} volt=${volt.size} chutil=${chutil.size} " +
            "stats=${if (stats) "yes" else "no"} " +
            "roles=${top(roleOf.values)} hw=${top(hardwareOf.values)}"

    fun reset() {
        known.clear()
        roleOf.clear()
        hardwareOf.clear()
        listOf(temp, hum, press, lux, wind, batt, volt, chutil).forEach { it.clear() }
        stats = false
    }

    private fun top(names: Collection<String>): String {
        if (names.isEmpty()) return "-"
        return names.groupingBy { it }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(TOP).joinToString(",") { "${it.key}:${it.value}" }
    }

    private companion object {
        const val TOP = 5
    }
}
