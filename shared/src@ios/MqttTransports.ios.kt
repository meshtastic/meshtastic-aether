package org.meshtastic.aether

import org.meshtastic.mqtt.MqttTransportFactory
import org.meshtastic.mqtt.plus
import org.meshtastic.mqtt.transport.tcp.TcpTransportFactory
import org.meshtastic.mqtt.transport.ws.WebSocketTransportFactory

internal actual fun mqttTransports(): MqttTransportFactory = TcpTransportFactory() + WebSocketTransportFactory()
