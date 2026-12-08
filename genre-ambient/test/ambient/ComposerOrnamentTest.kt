package org.meshtastic.aether.ambient

import org.meshtastic.aether.mesh.ConnectionState
import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.music.ControlEvent
import org.meshtastic.aether.music.Day
import org.meshtastic.aether.music.LocalMoment
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Ornaments
import org.meshtastic.aether.music.Texture
import org.meshtastic.aether.music.Voice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ComposerOrnamentTest : ComposerTestBase() {

    @Test
    fun `packets during warm-up make no ornaments and after it they do`() {
        val c = malletComposer(12L, sr)
        c.advance(0, lookahead, moment(0))
        c.onEvent(MeshEvent.Connection(ConnectionState.WarmingUp, t0))
        for (i in 0 until 20) c.onEvent(heard(i + 1L, atMs = t0 + i * 50L))
        val warm = c.drive(sr / 4L, 5)
        assertTrue(warm.notes.none { it.voice in ornamentVoices })
        c.onEvent(MeshEvent.Connection(ConnectionState.Connected, t0 + 5_000))
        for (i in 0 until 20) c.onEvent(heard(i + 1L, atMs = t0 + 5_000 + i * 50L))
        val live = c.drive(5L * sr, 5)
        assertTrue(live.notes.any { it.voice == Voice.Mallet })
    }

    @Test
    fun `a quiet mesh brings recent nodes back as soft notes`() {
        val c = voicedComposer(13L, sr, (1L..3L).associateWith { Voice.Glass })
        c.advance(0, lookahead, moment(0))
        for (i in 1L..3L) c.onEvent(heard(i, atMs = t0 + i * 100))
        val run = c.drive(sr / 4L, 20 * 60)
        val memory = run.notes.filter { it.voice == Voice.Glass && it.node in 1L..3L && it.velocity == 0.15f }
        assertTrue(memory.isNotEmpty(), "no memory notes in twenty quiet minutes")
    }

    @Test
    fun `a busy mesh gets no memory notes`() {
        val c = malletComposer(13L, sr)
        c.advance(0, lookahead, moment(0))
        for (s in 0 until 600) for (k in 0 until 3) c.onEvent(heard(1L + k, atMs = t0 + s * 1000L + k * 300))
        val memory = c.drive(sr / 4L, 600).notes.filter { it.node in 1L..3L && it.velocity == 0.15f }
        assertTrue(memory.isEmpty())
    }

    @Test
    fun `a node east of the origin pans right and one to the west pans left`() {
        val c = malletComposer(14L, sr)
        c.origin = GeoPoint(45.0, 10.0)
        c.advance(0, lookahead, moment(0))
        c.onEvent(MeshEvent.NodeSeen(1L, null, GeoPoint(45.0, 10.5), false, t0))
        c.onEvent(MeshEvent.NodeSeen(2L, null, GeoPoint(45.0, 9.5), false, t0))
        c.onEvent(heard(1L, atMs = t0 + 500))
        c.onEvent(heard(2L, atMs = t0 + 2500))
        val mallets = c.drive(sr / 4L, 6).notes.filter { it.voice == Voice.Mallet }
        val pans = mallets.map { it.pan }
        assertTrue(pans.any { it > 0.5f } && pans.any { it < -0.5f })
    }

    @Test
    fun `a node first seen this session adds one soft pad swell`() {
        fun go(withNode: Boolean): List<NoteEvent> {
            val c = malletComposer(15L, sr)
            c.advance(0, lookahead, moment(0))
            if (withNode) c.onEvent(MeshEvent.NodeSeen(5L, "x", null, true, t0))
            return c.drive(sr / 4L, 5).notes
        }
        val extra = go(true) - go(false).toSet()
        assertEquals(1, extra.size)
        assertEquals(Voice.Pad, extra.single().voice)
    }

    @Test
    fun `ornaments land at frame precision a year into the run`() {
        val far = 1_500_000_000_000L
        val c = malletComposer(16L, sr)
        c.advance(far, lookahead, moment(far))
        c.onEvent(heard(3L, atMs = moment(far).epochMillis))
        val first = c.drive(far + step, 3).notes.first { it.voice == Voice.Mallet }
        val grid = (Ornaments.GRID_SECONDS * sr).toLong()
        assertTrue(first.atFrame >= far + step, "started at ${first.atFrame}")
        assertTrue(first.atFrame <= far + step + grid + sr / 50, "started ${first.atFrame - far} after the packet")
    }

    @Test
    fun `an old packet past its TTL is dropped rather than played late`() {
        val c = malletComposer(17L, sr)
        c.advance(0, lookahead, moment(0))
        c.onEvent(heard(3L, atMs = t0 - 10_000))
        assertTrue(c.drive(sr / 4L, 5).notes.none { it.voice in ornamentVoices })
    }

    @Test
    fun `day rollover with a weather range of one reading yields finite textures`() {
        val c = malletComposer(18L, sr)
        c.onEvent(MeshEvent.Environment(1L, 12f, 55f, 1005f, 3f, 200f, t0))
        c.advance(0, lookahead, LocalMoment(7, 1439, t0))
        val out = c.advance(step, lookahead, LocalMoment(1, 0, t0 + 60_000))
        val all = out.controls.filterIsInstance<ControlEvent.SetTexture>()
        val texture = c.drive(2L * step, 30, minute = 0).controls.filterIsInstance<ControlEvent.SetTexture>() + all
        assertTrue(texture.isNotEmpty())
        texture.forEach { t ->
            listOf(
                t.texture.brightness,
                t.texture.reverbSize,
                t.texture.reverbWet,
                t.texture.detune,
                t.texture.shimmer,
                t.texture.noise
            )
                .forEach { assertTrue(!it.isNaN() && it in 0f..1f) }
        }
    }

    private fun firstTexture(c: Composer, epoch: Long): Texture =
        c.advance(
            0,
            lookahead,
            LocalMoment(3, 600, epoch)
        ).controls.filterIsInstance<ControlEvent.SetTexture>().first().texture

    private fun temp(node: Long, c: Float, at: Long) = MeshEvent.Environment(node, c, null, null, null, null, at)

    @Test
    fun `weather is the median across nodes rather than the last node to report`() {
        val three = malletComposer(24L, sr)
        three.onEvent(temp(3L, 20f, t0))
        three.onEvent(temp(1L, 10f, t0 + 1000))
        three.onEvent(temp(2L, 30f, t0 + 2000))
        val one = malletComposer(24L, sr)
        one.onEvent(temp(9L, 10f, t0))
        one.onEvent(temp(9L, 30f, t0 + 1000))
        one.onEvent(temp(9L, 20f, t0 + 2000))
        assertEquals(firstTexture(one, t0 + 3000).brightness, firstTexture(three, t0 + 3000).brightness, 1e-6f)
    }

    @Test
    fun `a node that has not reported for an hour drops out of the weather median`() {
        val min = 60_000L
        val two = malletComposer(25L, sr)
        two.onEvent(temp(1L, 30f, t0))
        two.onEvent(temp(2L, 10f, t0 + 30 * min))
        val one = malletComposer(25L, sr)
        one.onEvent(temp(1L, 30f, t0))
        one.onEvent(temp(1L, 10f, t0 + 30 * min))
        assertEquals(firstTexture(one, t0 + 75 * min).brightness, firstTexture(two, t0 + 75 * min).brightness, 1e-6f)
    }

    @Test
    fun `bed notes carry a fixed velocity and the form level reaches the synth only through the layer levels`() {
        val run = malletComposer(2L, sr).drive(0, 3600)
        assertEquals(1, run.notes.filter { it.voice == Voice.Drone }.map { it.velocity }.toSet().size)
        assertTrue(run.notes.filter { it.voice == Voice.Shimmer }.map { it.velocity }.toSet().size <= 1)
        assertTrue(run.notes.filter { it.voice == Voice.Pad }.map { it.velocity }.toSet().size <= 3)
        val textures = run.controls.filterIsInstance<ControlEvent.SetTexture>().map { it.texture }
        assertTrue(textures.all { it.layerLevels.keys == bedVoices }, "ornament voices must not be scaled by the form")
        assertTrue(textures.map { it.layerLevels.getValue(Voice.Drone) }.toSet().size > 10)
    }

    @Test
    fun `ornaments sound at their own velocity even where the form has gone silent`() {
        val seed = 31L
        val form = Form(seed)
        val tRest = (0 until 3 * 3600 step 5).first { Form.visible(form.levels(it.toDouble())) < 0.001f }
        val f = tRest * sr.toLong()
        val c = malletComposer(seed, sr)
        c.advance(f, lookahead, moment(f))
        c.onEvent(heard(77L, atMs = moment(f).epochMillis))
        val mallet = c.drive(f + step, 3).notes.first { it.voice == Voice.Mallet }
        assertEquals(0.425f, mallet.velocity, 1e-6f)
        assertTrue(
            c.drive(
                f + 4L * sr,
                20
            ).controls.filterIsInstance<ControlEvent.SetTexture>().all { it.texture.layerLevels.keys == bedVoices }
        )
    }

    @Test
    fun `the shimmer plays in the pad's register not two octaves above it`() {
        val seed = (1L..30L).first { s ->
            Form(s).let { form ->
                (0 until 4 * 3600 step 10).any { form.levels(it.toDouble()).getValue(Voice.Shimmer) > 0.3f }
            }
        }
        val form = Form(seed)
        val tSec = (0 until 4 * 3600 step 10).first { form.levels(it.toDouble()).getValue(Voice.Shimmer) > 0.3f }
        val f = tSec.toLong() * sr
        val c = malletComposer(seed, sr)
        val run = c.drive(f, 180)
        val shimmer = run.notes.filter { it.voice == Voice.Shimmer }
        assertTrue(shimmer.isNotEmpty(), "no shimmer note near second $tSec for seed $seed")
        val padPitches = run.notes.filter { it.voice == Voice.Pad }.map { it.pitchHz }.toSet()
        assertTrue(
            shimmer.all { it.pitchHz in padPitches },
            "shimmer ${shimmer.map { it.pitchHz }} vs pads $padPitches"
        )
    }

    private fun link(
        node: Long,
        to: Long? = null,
        relay: Int? = null,
        toUs: Boolean = false,
        hops: Int? = 6,
    ) = MeshEvent.PacketHeard(node, PacketKind.Position, null, null, hops, false, t0, to, relay, toUs)

    private fun primedMallet(seed: Long): Composer =
        malletComposer(seed, sr).also { it.advance(0, lookahead, moment(0)) }

    private fun Composer.know(vararg nodes: Long) {
        for (n in nodes) onEvent(MeshEvent.NodeSeen(n, null, null, false, t0))
    }

    private fun hzOf(node: Long, c: Composer): Double =
        Ornaments.pitchHz(node, c.chord, Day.at(moment(0)).rootHz)

    private fun mallets(c: Composer, seconds: Int = 6) =
        c.drive(sr / 4L, seconds).notes.filter { it.voice == Voice.Mallet }.sortedBy { it.atFrame }

    /** The echoes of a lone packet in a quiet mesh: what follows its node's motif. */
    private fun echoes(c: Composer, node: Long) = mallets(c).drop(Motifs.of(node).size)

    @Test
    fun `a call to us is drier shorter brighter and louder than the same packet as a broadcast`() {
        fun first(to: Long, toUs: Boolean): NoteEvent {
            val c = malletComposer(21L, sr)
            c.advance(0, lookahead, moment(0))
            c.onEvent(link(5L, to = to, toUs = toUs, hops = 4))
            return mallets(c).first()
        }
        val call = first(77L, true)
        val broadcast = first(Ornaments.BROADCAST, false)
        assertTrue(call.reverbSend < broadcast.reverbSend)
        assertTrue(call.durationFrames < broadcast.durationFrames)
        assertTrue(call.velocity > broadcast.velocity)
        assertTrue(call.brightness > broadcast.brightness)
    }

    @Test
    fun `a broadcast sounds a slightly wider reverb send than a packet of unknown destination`() {
        fun send(to: Long?): Float {
            val c = malletComposer(22L, sr)
            c.advance(0, lookahead, moment(0))
            c.onEvent(link(5L, to = to, hops = 4))
            return mallets(c).first().reverbSend
        }
        assertEquals(send(null) + 0.05f, send(Ornaments.BROADCAST), 1e-6f)
    }

    @Test
    fun `a self event sets the origin and a node east of it then pans right`() {
        val c = malletComposer(23L, sr)
        c.onEvent(MeshEvent.Self(1L, "me", GeoPoint(45.0, 10.0), t0))
        assertEquals(GeoPoint(45.0, 10.0), c.origin)
        c.advance(0, lookahead, moment(0))
        c.onEvent(MeshEvent.NodeSeen(2L, null, GeoPoint(45.0, 10.5), false, t0))
        c.onEvent(heard(2L, atMs = t0 + 500))
        assertTrue(mallets(c).all { it.pan > 0.5f })
    }

    @Test
    fun `an echo after a resolved relay plays the relay's pitch and the later echo the source's`() {
        val source = 1000L
        val relay = (2000L..2255L).first {
            hzOf(it, primedMallet(24L)) != hzOf(source, primedMallet(24L))
        }
        // The relay sings, so its answer stays out of the Mallet echoes.
        val c = voicedComposer(24L, sr, mapOf(relay to Voice.Choir))
        c.advance(0, lookahead, moment(0))
        c.know(source, relay)
        c.onEvent(link(source, relay = (relay and 0xFF).toInt()))
        val notes = echoes(c, source)
        assertEquals(2, notes.size)
        assertEquals(listOf(hzOf(relay, c), hzOf(source, c)), notes.map { it.pitchHz })
    }

    @Test
    fun `an unresolved relay keeps every echo on the source pitch`() {
        val source = 1000L
        val c = malletComposer(25L, sr)
        c.advance(0, lookahead, moment(0))
        c.know(source, 3001L, 3002L)
        c.onEvent(link(source, relay = 0x77))
        val notes = echoes(c, source)
        assertEquals(2, notes.size)
        assertEquals(setOf(hzOf(source, c)), notes.map { it.pitchHz }.toSet())
    }

    @Test
    fun `a relay byte shared by two known nodes keeps the echoes on the source pitch`() {
        val source = 1000L
        val c = malletComposer(26L, sr)
        c.advance(0, lookahead, moment(0))
        c.know(source, 0x1105L, 0x2205L)
        c.onEvent(link(source, relay = 0x05))
        assertEquals(setOf(hzOf(source, c)), echoes(c, source).map { it.pitchHz }.toSet())
    }

    @Test
    fun `a relay byte matching only our own node is not resolved`() {
        val source = 1000L
        val me = (2000L..2255L).first {
            hzOf(it, primedMallet(27L)) != hzOf(source, primedMallet(27L))
        }
        val c = malletComposer(27L, sr)
        c.onEvent(MeshEvent.Self(me, null, null, t0))
        c.advance(0, lookahead, moment(0))
        c.know(source, me)
        c.onEvent(link(source, relay = (me and 0xFF).toInt()))
        assertEquals(setOf(hzOf(source, c)), echoes(c, source).map { it.pitchHz }.toSet())
    }

    @Test
    fun `a route phrase plays bells through the route nodes in order`() {
        val c = malletComposer(28L, sr)
        c.advance(0, lookahead, moment(0))
        val route = listOf(11L, 12L, 13L, 14L)
        c.onEvent(MeshEvent.Route(route, t0))
        val bells = c.drive(sr / 4L, 6).notes.filter { it.voice == Voice.Bell }.sortedBy { it.atFrame }
        assertEquals(route.map { hzOf(it, c) }, bells.map { it.pitchHz })
    }

    @Test
    fun `route phrases inside a packet burst keep the ornament slot cap`() {
        val c = malletComposer(29L, sr)
        c.advance(0, lookahead, moment(0))
        for (i in 0 until 200) c.onEvent(heard(100L + i, atMs = t0 + i * 5L))
        repeat(5) { c.onEvent(MeshEvent.Route(listOf(1L, 2L, 3L, 4L, 5L, 6L), t0)) }
        val orn = c.drive(sr / 4L, 12).notes.filter { it.voice in ornamentVoices }
        assertEquals(Ornaments.SLOT_CAP, maxSounding(orn))
    }

    private fun dyadExtras(vararg at: Long): Int {
        fun run(withEvents: Boolean): List<NoteEvent> {
            val c = malletComposer(30L, sr)
            c.advance(0, lookahead, moment(0))
            c.know(1L, 2L, 3L)
            val out = ArrayList<NoteEvent>()
            var f = sr / 4L
            for (ms in at) {
                if (withEvents) c.onEvent(MeshEvent.Neighbors(1L, listOf(9L, 2L, 3L), t0 + ms))
                val end = (ms / 1000 + 5) * sr
                while (f < end) {
                    out += c.advance(f, lookahead, moment(f)).notes
                    f += step
                }
            }
            return out
        }
        return (run(true) - run(false).toSet()).count { it.voice == Voice.Pad }
    }

    @Test
    fun `neighbor reports sound one pad dyad of two roles per minute at most`() {
        assertEquals(2, dyadExtras(0L, 30_000L))
        assertEquals(4, dyadExtras(0L, 30_000L, 61_000L))
    }
}
