package org.meshtastic.aether.visual

import kotlin.concurrent.Volatile

/**
 * Which of the flat scene's draw passes run, for measuring what each costs on a device: a snapshot's adb hook turns
 * passes off by name and on again, and the renderer skips the ones that are off. Everything is on unless a hook says
 * otherwise, and nothing saves the choice. Read once per pass per frame, without allocating.
 */
object ScenePasses {
    /** The passes by name, in drawing order. */
    val NAMES = listOf("background", "edges", "anchor", "halos", "cores", "pulses", "ripples")

    @Volatile
    private var off = 0

    /** Whether the pass at [index] in [NAMES] runs. */
    fun on(index: Int): Boolean = off and (1 shl index) == 0

    /** Turns off the comma-separated passes in [names] and every other one on; an empty list turns all on. */
    fun setOff(names: String): Boolean {
        var mask = 0
        for (raw in names.split(',')) {
            val name = raw.trim()
            if (name.isEmpty()) continue
            val i = NAMES.indexOf(name)
            if (i < 0) return false
            mask = mask or (1 shl i)
        }
        off = mask
        return true
    }

    /** The passes now off, by name. */
    fun describeOff(): String = NAMES.filterIndexed { i, _ -> !on(i) }.joinToString(",").ifEmpty { "none" }

    const val BACKGROUND = 0
    const val EDGES = 1
    const val ANCHOR = 2
    const val HALOS = 3
    const val CORES = 4
    const val PULSES = 5
    const val RIPPLES = 6
}
