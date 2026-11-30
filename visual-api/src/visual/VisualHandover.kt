package org.meshtastic.aether.visual

/**
 * While one visual fades into another ([SceneModel.switchTo]), which of the two draws each node: every node hands
 * over at its own moment in the fade, so a view draws about one scene's worth throughout. Outside a fade the chosen
 * visual draws everything.
 */
class VisualHandover internal constructor() {
    /** The visual fading away, until its fade ends; null when none is running. */
    var leaving: VisualInstance? = null
        private set
    private var leavingOf: SceneVisual? = null
    private var seconds = 0.0
    private var elapsed = 0.0

    /** How far the running fade has gone, 0 to 1; 1 when none is running. */
    val fade: Double get() = if (leaving == null) 1.0 else (elapsed / seconds).coerceIn(0.0, 1.0)

    /**
     * Whether [instance] draws [node] this frame: always outside a fade, and during one the leaving visual until the
     * node's own moment and the new visual after it. Edges and pulses go with the node they start from.
     */
    fun draws(instance: VisualInstance, node: Long): Boolean {
        val gone = leaving ?: return true
        val handedOver = moment(node) < fade
        return if (instance === gone) !handedOver else handedOver
    }

    /** [instance]'s share of what the whole scene draws, such as a backdrop it cannot hand over node by node. */
    fun share(instance: VisualInstance): Float = when {
        leaving == null -> 1f
        instance === leaving -> (1 - fade).toFloat()
        else -> fade.toFloat()
    }

    internal fun start(from: VisualInstance, of: SceneVisual, seconds: Double) {
        leaving = from
        leavingOf = of
        this.seconds = seconds
        elapsed = 0.0
    }

    /** Moves the fade on by [dtSeconds]; returns the visual that left when this ends it, else null. */
    internal fun advance(dtSeconds: Double): SceneVisual? {
        elapsed += dtSeconds
        return if (elapsed >= seconds) end() else null
    }

    /** Ends any fade at once; returns the visual that left, or null when none was running. */
    internal fun end(): SceneVisual? {
        val gone = leavingOf
        leaving = null
        leavingOf = null
        return gone
    }

    /** A node's moment in a fade, 0 until 1, spread evenly and fixed by its number. */
    private fun moment(node: Long): Double {
        var h = node * MIX
        h = h xor (h ushr SHIFT)
        return (h ushr DROP).toDouble() / SPAN
    }

    private companion object {
        const val MIX = -0x61c8864680b583ebL
        const val SHIFT = 29
        const val DROP = 11
        const val SPAN = 9007199254740992.0 // 2^53
    }
}
