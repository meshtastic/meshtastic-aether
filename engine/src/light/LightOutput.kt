package org.meshtastic.aether.light

/** A strip of RGB LEDs on the network that shows the scene. */
interface LightOutput {
    /** The address the frames go to, as the person gave it. */
    val name: String

    /** How sending is going now; read from any thread. */
    val state: LightState

    /**
     * Shows the first [leds] pixels of [rgb] (red, green, blue, one byte each): the output copies them and sends them
     * on its own thread, dropping a frame it had not sent yet. Never blocks and never touches the network itself.
     */
    fun show(rgb: ByteArray, leds: Int)

    /** Stops sending and releases the socket; the controller returns to its own effect after its realtime timeout. */
    fun close()
}

/** How an output's sending is going. */
enum class LightState {
    /** Frames are going out, or the first has not been tried yet. */
    Sending,

    /** The host name does not resolve; the lookup repeats every few seconds. */
    NotFound,

    /** The last send failed; it is tried again after a short wait. */
    CantSend,
}

/**
 * The lights the settings screen keeps: [target] is the controller's address (`host` or `host:port`), null for none,
 * and [leds] how many LEDs its strip has.
 */
data class LightChoice(val target: String? = null, val leds: Int = DEFAULT_LEDS) {
    companion object {
        const val DEFAULT_LEDS = 60
        const val MIN_LEDS = 1

        /** Four DDP packets a frame: Aether's own cap, the most WLED's late-packet filter allows for. */
        const val MAX_LEDS = 4 * DdpEncoder.PIXELS_PER_PACKET
    }
}

/** Whether Aether can send to network lights here; the settings screen shows its Lights section only where it can. */
expect fun lightsSupported(): Boolean

/** An output sending to [target]; null where Aether has no network lights. It opens even if the host is unreachable. */
expect fun openLightOutput(target: LightTarget): LightOutput?
