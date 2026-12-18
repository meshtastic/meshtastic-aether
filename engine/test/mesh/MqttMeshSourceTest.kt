package org.meshtastic.aether.mesh

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import org.meshtastic.proto.Data
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.ServiceEnvelope
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals

private class FakeBroker : MqttFeed {
    override val frames = MutableSharedFlow<MqttFrame>()
    override val state = MutableStateFlow(BrokerState.Disconnected)
}

@OptIn(ExperimentalCoroutinesApi::class)
class MqttMeshSourceTest {
    // Regression: the client starts out disconnected; reporting that as Lost would make the engine reopen at once.
    @Test
    fun `a broker that has not connected yet is Connecting and only a drop after a connection is Lost`() = runTest {
        val feed = FakeBroker()
        val got = mutableListOf<MeshEvent>()
        backgroundScope.launch {
            MqttMeshSource(
                feed,
                listOf(ChannelKeys.DEFAULT),
                { 0L },
                EmptyCoroutineContext,
            ).events.collect { got += it }
        }
        runCurrent()
        feed.state.value = BrokerState.Connecting
        runCurrent()
        feed.state.value = BrokerState.Connected
        runCurrent()
        feed.state.value = BrokerState.Disconnected
        runCurrent()
        val states = got.filterIsInstance<MeshEvent.Connection>().map { it.state }
        assertEquals(
            listOf(
                ConnectionState.Connecting,
                ConnectionState.Connecting,
                ConnectionState.Connected,
                ConnectionState.Lost,
            ),
            states,
        )
    }

    // The link reports a drop after the subscribe as Lost, so a Connected the collector missed still leads to a reopen.
    @Test
    fun `a drop after a subscribe is Lost even when Connected was not seen`() = runTest {
        val feed = FakeBroker()
        val got = mutableListOf<MeshEvent>()
        backgroundScope.launch {
            MqttMeshSource(
                feed,
                listOf(ChannelKeys.DEFAULT),
                { 0L },
                EmptyCoroutineContext,
            ).events.collect { got += it }
        }
        runCurrent()
        feed.state.value = BrokerState.Lost
        runCurrent()
        assertEquals(ConnectionState.Lost, got.filterIsInstance<MeshEvent.Connection>().last().state)
    }

    @Test
    fun `a frame from the broker reaches the engine as a heard packet`() = runTest {
        val feed = FakeBroker()
        val got = mutableListOf<MeshEvent>()
        backgroundScope.launch {
            MqttMeshSource(
                feed,
                listOf(ChannelKeys.DEFAULT),
                { 42L },
                EmptyCoroutineContext,
            ).events.collect { got += it }
        }
        runCurrent()
        val packet = MeshPacket.Builder().from(0x10).id(1)
            .decoded(Data.Builder().portnum(PortNum.TEXT_MESSAGE_APP).payload(ByteArray(2).toByteString()).build())
            .build()
        val bytes = ServiceEnvelope.ADAPTER.encode(
            ServiceEnvelope.Builder().packet(packet).channel_id("LongFast").build(),
        )
        feed.frames.emit(MqttFrame("msh/US/2/e/LongFast/!00000001", bytes))
        runCurrent()
        val heard = got.filterIsInstance<MeshEvent.PacketHeard>().single()
        assertEquals(PacketKind.Text, heard.kind)
        assertEquals(42L, heard.atMillis)
    }
}
