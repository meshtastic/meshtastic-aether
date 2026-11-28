package org.meshtastic.aether.ui

import org.meshtastic.aether.ble.BleRadio
import org.meshtastic.aether.ble.createBleTransport
import org.meshtastic.aether.createTcpTransport
import org.meshtastic.aether.mesh.MeshSource
import org.meshtastic.aether.mesh.SdkMeshSource
import org.meshtastic.aether.serial.createSerialTransport
import org.meshtastic.sdk.InMemoryStorageProvider
import org.meshtastic.sdk.RadioClient
import org.meshtastic.sdk.RadioTransport
import org.meshtastic.sdk.transport.websocket.WebSocketTransport

/** A live connection: [source] feeds the engine, [connect] opens it and [disconnect] closes it. */
internal interface SessionLink {
    val source: MeshSource

    suspend fun connect()

    suspend fun disconnect()
}

/** A live connection to a node through the SDK. */
internal class LiveLink(transport: RadioTransport) : SessionLink {
    private val client: RadioClient = RadioClient.Builder()
        .transport(transport)
        .storage(InMemoryStorageProvider())
        .autoReconnect()
        .build()

    override val source = SdkMeshSource(client, nowMillis = ::nowMillis)

    override suspend fun connect() = client.connect()

    override suspend fun disconnect() = client.disconnect()

    companion object {
        fun webSocket(url: String): LiveLink = LiveLink(WebSocketTransport(url))

        fun ble(radio: BleRadio): LiveLink? = createBleTransport(radio)?.let { LiveLink(it) }

        fun tcp(host: String, port: Int): LiveLink? = createTcpTransport(host, port)?.let { LiveLink(it) }

        fun serial(path: String): LiveLink? = createSerialTransport(path)?.let { LiveLink(it) }
    }
}
