package org.meshtastic.aether.mesh

import okio.ByteString.Companion.toByteString
import org.meshtastic.proto.Data
import org.meshtastic.proto.EnvironmentMetrics
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Telemetry

/** [edit] sets the radio fields a test cares about (hops, snr, rssi, via_mqtt, to, relay_node). */
internal fun decodedPacket(
    from: Int,
    port: PortNum,
    payload: ByteArray = ByteArray(0),
    requestId: Int = 0,
    edit: MeshPacket.Builder.() -> Unit = {},
): MeshPacket = MeshPacket.Builder().also { b ->
    b.from = from
    b.decoded = Data.Builder().also { d ->
        d.portnum = port
        d.payload = payload.toByteString()
        d.request_id = requestId
    }.build()
    b.edit()
}.build()

/** [edit] sets the radio fields a test cares about (hops, snr, rssi, via_mqtt, to, relay_node). */
internal fun encryptedPacket(
    from: Int,
    edit: MeshPacket.Builder.() -> Unit = {},
): MeshPacket = MeshPacket.Builder().also { b ->
    b.from = from
    b.encrypted = byteArrayOf(9, 8, 7, 6).toByteString()
    b.edit()
}.build()

internal fun frame(p: MeshPacket): FromRadio = FromRadio.Builder().also { it.packet = p }.build()

internal fun envTelemetry(tempC: Float, humidity: Float, pressure: Float): Telemetry =
    Telemetry.Builder().also { t ->
        t.environment_metrics = EnvironmentMetrics.Builder().also { e ->
            e.temperature = tempC
            e.relative_humidity = humidity
            e.barometric_pressure = pressure
        }.build()
    }.build()
