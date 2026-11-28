package org.meshtastic.aether.ui

/** The transports the connect screen can start a session over; one pane shows at a time. */
internal enum class Transport(val label: String) {
    Network("Network"),
    Bluetooth("Bluetooth"),
    Serial("USB"),
    WebSocket("WebSocket"),
    Mqtt("MQTT"),
    Demo("Demo"),
    ;

    /** Bluetooth and USB pick a radio from a list, so their panes have no Connect button. */
    val picksFromList: Boolean get() = this == Bluetooth || this == Serial
}

/**
 * The transports this target can offer, real ones first and the demo last: WebSocket, MQTT and the demo everywhere,
 * TCP, Bluetooth and USB serial only where the platform has them.
 */
internal fun availableTransports(supportsTcp: Boolean, bluetooth: Boolean, serial: Boolean = false): List<Transport> =
    listOfNotNull(
        Transport.Network.takeIf { supportsTcp },
        Transport.Bluetooth.takeIf { bluetooth },
        Transport.Serial.takeIf { serial },
        Transport.WebSocket,
        Transport.Mqtt,
        Transport.Demo,
    )

/**
 * The kind the connect screen opens on: the pending link's while its countdown runs, else the one last chosen, else the
 * first real link the platform offers (Network, or WebSocket on the web).
 */
internal fun initialTransport(kinds: List<Transport>, pending: Transport?, lastChosen: Transport?): Transport =
    pending?.takeIf { it in kinds } ?: lastChosen?.takeIf { it in kinds } ?: kinds.first()

/** The kind whose pane shows a saved [link], or null when no pane edits it (the replay, a scanned radio). */
internal fun LinkChoice.transport(): Transport? = when (this) {
    LinkChoice.Demo -> Transport.Demo
    is LinkChoice.Tcp -> Transport.Network
    is LinkChoice.WebSocket -> Transport.WebSocket
    is LinkChoice.Mqtt -> Transport.Mqtt
    is LinkChoice.Ble -> Transport.Bluetooth
    is LinkChoice.Serial -> Transport.Serial
    LinkChoice.Replay -> null
}
