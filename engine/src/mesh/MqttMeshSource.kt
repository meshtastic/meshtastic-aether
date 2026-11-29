package org.meshtastic.aether.mesh

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext
import kotlin.time.TimeSource

/** A message from the broker: the [topic] it was published on and its [payload] bytes. */
class MqttFrame(val topic: String, val payload: ByteArray)

/** Where the broker connection stands, in the terms [MqttMeshSource] needs. */
enum class BrokerState {
    Connecting,
    Connected,
    Disconnected,

    /** Disconnected after the subscriptions were accepted, whether or not [Connected] was seen in between. */
    Lost,
}

/** The slice of an MQTT client the source reads, so tests feed frames without a broker. */
interface MqttFeed {
    val frames: Flow<MqttFrame>
    val state: Flow<BrokerState>
}

/**
 * Live mesh traffic from a Meshtastic MQTT broker: receive-only, decoded by [MqttMapper]. The broker keeps no node
 * database and retains nothing, so there is no snapshot to flush and no warm-up; there is no own node either, so no
 * `Self` is sent and the scene centers on the nodes it hears. A [NodeWindow] holds a region's firehose to the nodes the
 * scene can draw at full frame rate, and decoding runs off the main thread.
 */
class MqttMeshSource(
    private val feed: MqttFeed,
    private val keys: List<ByteArray>,
    private val nowMillis: () -> Long,
    private val decodeContext: CoroutineContext = Dispatchers.Default,
    private val elapsedMillis: () -> Long = monotonicMillis(),
) : MeshSource {
    override val events: Flow<MeshEvent> = channelFlow {
        val mapper = MqttMapper(keys)
        val window = NodeWindow()
        launch {
            feed.frames.collect { f ->
                val now = nowMillis()
                val elapsed = elapsedMillis()
                for (e in mapper.map(f.topic, f.payload, now)) window.admit(e, now, elapsed).forEach { send(it) }
            }
        }
        var wasConnected = false
        feed.state.collect { s ->
            val link = when (s) {
                BrokerState.Connecting -> ConnectionState.Connecting
                BrokerState.Connected -> ConnectionState.Connected.also { wasConnected = true }
                // The client starts out disconnected, and a first connect that fails throws to the engine, which shows
                // why and retries; only a drop after a connection is Lost.
                BrokerState.Disconnected -> if (wasConnected) ConnectionState.Lost else ConnectionState.Connecting
                BrokerState.Lost -> ConnectionState.Lost.also { wasConnected = true }
            }
            send(MeshEvent.Connection(link, nowMillis()))
        }
    }.flowOn(decodeContext)
}

/** Milliseconds since this was called, from a clock that wall-clock changes do not move. */
private fun monotonicMillis(): () -> Long {
    val start = TimeSource.Monotonic.markNow()
    return { start.elapsedNow().inWholeMilliseconds }
}
