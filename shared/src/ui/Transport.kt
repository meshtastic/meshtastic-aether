package org.meshtastic.aether.ui

/** The transports the connect screen can start a session over; one pane shows at a time. */
internal enum class Transport(val label: String) {
    Network("Network"),
    Bluetooth("Bluetooth"),
    Serial("USB"),
    Mqtt("MQTT"),
    Demo("Demo"),
    ;

    /** Bluetooth and USB pick a radio from a list, so their panes have no Connect button. */
    val picksFromList: Boolean get() = this == Bluetooth || this == Serial
}

/**
 * The transports this target can offer, real ones first and the demo last: Network (TCP or a WebSocket address, only
 * the latter in a browser), MQTT and the demo everywhere, Bluetooth and USB serial only where the platform has them.
 */
internal fun availableTransports(bluetooth: Boolean, serial: Boolean = false): List<Transport> = listOfNotNull(
    Transport.Network,
    Transport.Bluetooth.takeIf { bluetooth },
    Transport.Serial.takeIf { serial },
    Transport.Mqtt,
    Transport.Demo,
)

/** The transport a saved [name] picks; the WebSocket pane, folded into Network, opens Network. */
internal fun transportNamed(name: String?): Transport? =
    if (name == LEGACY_WEBSOCKET) Transport.Network else Transport.entries.firstOrNull { it.name == name }

private const val LEGACY_WEBSOCKET = "WebSocket"

/**
 * The kind the connect screen opens on: the pending link's while its countdown runs, else the one last chosen, else the
 * first real link the platform offers, Network.
 */
internal fun initialTransport(kinds: List<Transport>, pending: Transport?, lastChosen: Transport?): Transport =
    pending?.takeIf { it in kinds } ?: lastChosen?.takeIf { it in kinds } ?: kinds.first()

/** The kind whose pane shows a saved [link], or null when no pane edits it (the replay, a scanned radio). */
internal fun LinkChoice.transport(): Transport? = when (this) {
    LinkChoice.Demo -> Transport.Demo
    is LinkChoice.Tcp, is LinkChoice.WebSocket -> Transport.Network
    is LinkChoice.Mqtt -> Transport.Mqtt
    is LinkChoice.Ble -> Transport.Bluetooth
    is LinkChoice.Serial -> Transport.Serial
    LinkChoice.Replay -> null
}
