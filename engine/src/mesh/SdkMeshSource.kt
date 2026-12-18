package org.meshtastic.aether.mesh

import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.NodeInfo
import org.meshtastic.proto.Telemetry
import org.meshtastic.sdk.NodeChange
import org.meshtastic.sdk.NodeId
import org.meshtastic.sdk.RadioClient
import kotlin.concurrent.Volatile
import org.meshtastic.sdk.ConnectionState as RadioState

/** The slice of [RadioClient] the source reads; [RadioClient] is final, so tests feed this instead. */
internal interface SdkFeed {
    val packets: Flow<MeshPacket>
    val fromRadio: Flow<FromRadio>
    val nodes: Flow<NodeChange>
    val connection: Flow<RadioState>
    val ownNode: Flow<NodeInfo?>
    fun ownNodeNum(): Long?

    /** The LoRa spreading factor our radio runs, once the config has landed. */
    fun spreadFactor(): Int?
    fun telemetry(node: Long): Flow<Telemetry>
}

private class RadioClientFeed(private val client: RadioClient) : SdkFeed {
    override val packets get() = client.packets
    override val fromRadio get() = client.fromRadio
    override val nodes get() = client.nodes
    override val connection get() = client.connection
    override val ownNode get() = client.ownNode
    override fun ownNodeNum(): Long? = client.ownNode.value?.num?.toNodeNum()
    override fun spreadFactor(): Int? =
        client.configBundle.value?.configs?.firstNotNullOfOrNull { it.lora }?.spreadFactorInUse()
    override fun telemetry(node: Long): Flow<Telemetry> = client.telemetry.observe(NodeId(node.toInt()))
}

/**
 * Live mesh through the SDK. After every `Connected` the source emits state-only events
 * (`NodeSeen`, `Environment`, `Health`, `Vitals`, `Stats`, `Self`) and no `PacketHeard`, `Neighbors` or `Route` for
 * [warmUpMillis], because the node snapshot and retained handshake packets flush at that point.
 */
class SdkMeshSource internal constructor(
    private val feed: SdkFeed,
    private val warmUpMillis: Long,
    private val nowMillis: () -> Long,
) : MeshSource {

    constructor(client: RadioClient, warmUpMillis: Long = WARM_UP_MILLIS, nowMillis: () -> Long) :
        this(RadioClientFeed(client), warmUpMillis, nowMillis)

    private class WarmUpGate {
        @Volatile var warmingUp = true
    }

    override val events: Flow<MeshEvent> = channelFlow {
        val seenThisSession = HashSet<Long>()
        val gate = WarmUpGate()

        launch {
            feed.packets.collect { p ->
                if (gate.warmingUp) return@collect
                PacketMapper.map(p, nowMillis(), feed.ownNodeNum())?.let { send(it) }
                p.toNeighbors(nowMillis())?.let { send(it) }
                p.toRoute(nowMillis())?.let { send(it) }
            }
        }
        launch {
            feed.fromRadio.collect { f ->
                if (!gate.warmingUp) RawFrameMapper.map(f, nowMillis(), feed.ownNodeNum())?.let { send(it) }
            }
        }
        launch {
            var last: MeshEvent.Self? = null
            feed.ownNode.collect { info ->
                val seen = info?.toNodeSeen(false, nowMillis()) ?: return@collect
                val prev = last
                if (prev == null || !prev.sameAs(seen)) {
                    MeshEvent.Self(seen.node, seen.name, seen.position, nowMillis()).also {
                        last = it
                        send(it)
                    }
                }
            }
        }
        feed.connection.collectLatest { state ->
            when (state) {
                is RadioState.Connected -> coroutineScope {
                    gate.warmingUp = warmUpMillis > 0L
                    send(MeshEvent.Connection(ConnectionState.WarmingUp, nowMillis(), feed.spreadFactor()))
                    launch {
                        if (warmUpMillis > 0L) delay(warmUpMillis)
                        gate.warmingUp = false
                        send(MeshEvent.Connection(ConnectionState.Connected, nowMillis()))
                    }
                    launch { observeNodes(this, seenThisSession) { send(it) } }
                }

                is RadioState.Connecting, is RadioState.Configuring -> {
                    gate.warmingUp = true
                    send(MeshEvent.Connection(ConnectionState.Connecting, nowMillis()))
                }

                else -> {
                    gate.warmingUp = true
                    send(MeshEvent.Connection(ConnectionState.Lost, nowMillis()))
                }
            }
        }
    }

    private suspend fun observeNodes(
        scope: kotlinx.coroutines.CoroutineScope,
        seenThisSession: HashSet<Long>,
        emit: suspend (MeshEvent) -> Unit,
    ) {
        val watching = HashMap<Long, Job>()
        suspend fun seen(info: NodeInfo) {
            val num = info.num.toNodeNum()
            val first = seenThisSession.add(num)
            emit(info.toNodeSeen(first, nowMillis()).heardUnless(num == feed.ownNodeNum()))
            if (num !in watching) {
                watching[num] = scope.launch {
                    feed.telemetry(num).collect { t ->
                        t.toEnvironment(num, nowMillis())?.let { emit(it) }
                        t.toHealth(num, nowMillis())?.let { emit(it) }
                        if (num == feed.ownNodeNum()) {
                            t.toVitals(nowMillis())?.let { emit(it) }
                            t.toStats(nowMillis())?.let { emit(it) }
                        }
                    }
                }
            }
        }
        feed.nodes.collect { change ->
            when (change) {
                is NodeChange.Snapshot -> change.nodes.values.forEach { seen(it) }

                is NodeChange.Added -> seen(change.node)

                is NodeChange.Updated -> seen(change.node)

                is NodeChange.Removed -> {
                    val num = change.nodeId.raw.toNodeNum()
                    watching.remove(num)?.cancel()
                    emit(MeshEvent.NodeGone(num, nowMillis()))
                }

                else -> Unit
            }
        }
    }
}

/** Our own entry is not a node we heard: with [own] it carries no heard time, SNR or hops to seed from. */
private fun MeshEvent.NodeSeen.heardUnless(own: Boolean) =
    if (own) copy(lastHeardMillis = null, snrDb = null, hopsAway = null) else this

/** True when [seen] names the same node, name and position as this `Self`: nothing new to announce. */
private fun MeshEvent.Self.sameAs(seen: MeshEvent.NodeSeen) =
    node == seen.node && name == seen.name && position == seen.position

/** How long after a connect the source reports state only: the node snapshot and retained packets flush then. */
internal const val WARM_UP_MILLIS = 5_000L
