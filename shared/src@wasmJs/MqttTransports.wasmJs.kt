package org.meshtastic.aether

import org.meshtastic.mqtt.MqttTransportFactory
import org.meshtastic.mqtt.transport.ws.WebSocketTransportFactory

/** A page cannot open raw sockets, so the browser reaches a broker over WebSocket only. */
internal actual fun mqttTransports(): MqttTransportFactory = WebSocketTransportFactory()
