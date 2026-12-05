package org.meshtastic.aether.light

/** A strip of RGB LEDs on the network that shows the scene. */
interface LightOutput {
    /** The address the frames go to, as the person gave it. */
    val name: String

    /**
     * Shows the first [leds] pixels of [rgb] (red, green, blue, one byte each): the output copies them and sends them
     * on its own thread, dropping a frame it had not sent yet. Never blocks and never touches the network itself.
     */
    fun show(rgb: ByteArray, leds: Int)

    /** Stops sending and releases the socket; the controller returns to its own effect after its realtime timeout. */
    fun close()
}

/**
 * The lights the settings screen keeps: [target] is the controller's address (`host` or `host:port`), null for none,
 * and [leds] how many LEDs its strip has.
 */
data class LightChoice(val target: String? = null, val leds: Int = DEFAULT_LEDS) {
    companion object {
        const val DEFAULT_LEDS = 60
        const val MIN_LEDS = 1

        /** Four DDP packets a frame, the most WLED takes before it renders. */
        const val MAX_LEDS = 4 * DdpEncoder.PIXELS_PER_PACKET
    }
}

/** Whether Aether can send to network lights here; the settings screen shows its Lights section only where it can. */
expect fun lightsSupported(): Boolean

/** An output sending to [target]; null where Aether has no network lights. It opens even if the host is unreachable. */
expect fun openLightOutput(target: LightTarget): LightOutput?
