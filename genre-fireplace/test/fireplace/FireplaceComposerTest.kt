package org.meshtastic.aether.fireplace

import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.music.ControlEvent
import org.meshtastic.aether.music.LocalMoment
import org.meshtastic.aether.music.NodeKind
import org.meshtastic.aether.music.NodeRegistry
import org.meshtastic.aether.music.NodeTimbre
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Ornaments
import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.music.Voice
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FireplaceComposerTest {
    private val sr = 48_000
    private val tick = sr / 10L
    private val lookahead = sr * 2L / 5

    private fun moment(frame: Long, day: Int = 3, startMinute: Int = 1320) = LocalMoment(
        dayOfWeek = day,
        minuteOfDay = (startMinute + (frame / sr / 60)).toInt() % 1440,
        epochMillis = frame * 1000L / sr,
    )

    private fun heard(from: Long, frame: Long, kind: PacketKind = PacketKind.Text, limited: Boolean = false) =
        MeshEvent.PacketHeard(
            from,
            kind,
            5f,
            -85,
            hopsTaken = 0,
            viaMqtt = false,
            atMillis = frame * 1000L / sr,
            limited = limited,
        )

    private class Run(val notes: List<NoteEvent>, val controls: List<ControlEvent>)

    private class Clock(val day: Int = 3, val startMinute: Int = 1320)

    private fun run(
        composer: FireplaceComposer,
        ticks: Int,
        from: Long = 0L,
        clock: Clock = Clock(),
        before: (Long) -> Unit = {},
    ): Run {
        val notes = ArrayList<NoteEvent>()
        val controls = ArrayList<ControlEvent>()
        var frame = from
        repeat(ticks) {
            before(frame)
            val out = composer.advance(frame, lookahead, moment(frame, clock.day, clock.startMinute))
            notes += out.notes
            controls += out.controls
            frame += tick
        }
        return Run(notes, controls)
    }

    // Design: a pure-fire genre, so a silent mesh must emit only percussion and the draught, no tempo, and textures.
    @Test
    fun `a silent mesh emits only fire sounds and textures and no tempo`() {
        val r = run(FireplaceComposer(seed = 1L, sampleRate = sr), ticks = 1200)
        val voices = r.notes.map { it.voice }.toSet()
        assertTrue(Voice.Clap in voices && Voice.Perc in voices, "$voices")
        assertTrue(voices.all { it.isPercussion || it == Voice.Breath }, "$voices")
        assertTrue(r.controls.none { it is ControlEvent.SetTempo })
        assertTrue(r.controls.any { it is ControlEvent.SetTexture })
        assertTrue(r.notes.all { it.node == null })
    }

    // Regression: the hearth runs on seconds, so a frames-for-seconds slip makes it silent or a roar of static.
    @Test
    fun `a quiet fire crackles at its design rate`() {
        val seconds = 120
        val notes = run(FireplaceComposer(seed = 2L, sampleRate = sr), ticks = seconds * 10).notes
        val crackles = notes.count { it.voice == Voice.Clap && it.atFrame < seconds * sr.toLong() }
        val expected = FireplacePatterns.CRACKLE_RATE * seconds
        assertTrue(abs(crackles - expected) < 5 * sqrt(expected), "$crackles crackles against $expected")
    }

    // Regression: each tick's lookahead overlaps the last, and a hearth that redraws its window plays every snap twice.
    @Test
    fun `overlapping lookahead windows never repeat a crackle`() {
        val notes = run(
            FireplaceComposer(seed = 4L, sampleRate = sr),
            ticks = 600,
        ).notes.filter { it.voice == Voice.Clap }
        val frames = notes.map { it.atFrame }
        assertEquals(frames.size, frames.toSet().size)
        assertEquals(frames.sorted(), frames)
    }

    // Design: the hour settles the fire once.
    // A settle kept by window instead of by a next-frame field repeats per tick.
    @Test
    fun `the hour settle plays once however the lookahead windows overlap`() {
        // The clock reads 22:59 at frame 0, so the hour falls at 60 s.
        val composer = FireplaceComposer(seed = 11L, sampleRate = sr)
        val kicks = run(composer, ticks = 1300, clock = Clock(startMinute = 1319)).notes
            .filter { it.voice == Voice.Kick }
        assertEquals(listOf(60L * sr), kicks.map { it.atFrame }, "settles at ${kicks.map { it.atFrame }}")
    }

    // Design: weekday picks the wood by stretching the band centres 2^(semitones/24); it must land once and in band.
    @Test
    fun `knocks sit in the weekday's wood band and never repeat across a day change`() {
        fun knocks(day: Int): List<NoteEvent> = run(
            FireplaceComposer(seed = 12L, sampleRate = sr),
            ticks = 6000,
            clock = Clock(day = day),
        ).notes.filter { it.voice == Voice.Perc }
        val days = (1..7).associateWith { knocks(it) }
        for ((day, list) in days) {
            val wood = FireplacePatterns.woodFor(org.meshtastic.aether.music.Theory.keySemitones(day).toDouble())
            assertTrue(list.size >= 5, "day $day knocked ${list.size} times")
            assertTrue(list.all { it.pitchHz in 85.0 * wood..140.0 * wood * 1.0001 }, "day $day $list")
        }
        val switching = FireplaceComposer(seed = 12L, sampleRate = sr)
        val first = run(switching, ticks = 3000, clock = Clock(day = 1)).notes
        val second = run(switching, ticks = 3000, from = 3000 * tick, clock = Clock(day = 5)).notes
        val frames = (first + second).filter { it.voice == Voice.Perc }.map { it.atFrame }
        assertEquals(frames.size, frames.toSet().size)
    }

    // Design: a packet's sound lands on the grid point its ripple was promised, the default estimateDueFrame.
    @Test
    fun `a packet sounds on the grid point its ripple was promised`() {
        val composer = FireplaceComposer(seed = 5L, sampleRate = sr)
        run(composer, ticks = 37)
        val frame = 37 * tick
        val due = composer.estimateDueFrame(renderedFrames = frame - tick, tickFrames = tick, sampleRate = sr)
        composer.onEvent(heard(from = 7L, frame = frame))
        val out = composer.advance(frame, lookahead, moment(frame))
        assertEquals(due, out.notes.filter { it.node == 7L }.minOf { it.atFrame })
    }

    // Design: 3 packets to a grid point, the rest spill to the next,
    // and none sounds more than the TTL after it arrived.
    @Test
    fun `a flood of packets gives at most three to a grid point and none later than the ttl`() {
        val composer = FireplaceComposer(seed = 5L, sampleRate = sr)
        run(composer, ticks = 20)
        val start = 20 * tick
        val notes = ArrayList<NoteEvent>()
        var frame = start
        repeat(30) { k ->
            if (k < 10) {
                for (n in 0 until 20) {
                    composer.onEvent(
                        heard(from = 100L + n, frame = frame, kind = PacketKind.Position),
                    )
                }
            }
            notes += composer.advance(frame, lookahead, moment(frame)).notes.filter { it.node != null }
            frame += tick
        }
        val perPoint = notes.groupBy { it.atFrame }.mapValues { it.value.size }
        assertEquals(FireplacePatterns.PACKETS_PER_POINT, perPoint.values.max(), "the flood never reached the cap")
        val ttlFrames = (Ornaments.TTL_SECONDS * sr).toLong()
        assertTrue(notes.all { it.atFrame <= start + 10 * tick + ttlFrames }, "a note sounds past the ttl")
    }

    // Design: nothing queues past the ornament TTL, a text's trailing crackles included.
    @Test
    fun `a text placed near its ttl sounds no flurry crackle past it`() {
        val composer = FireplaceComposer(seed = 5L, sampleRate = sr)
        run(composer, ticks = 20)
        val start = 20 * tick
        val arrived = start - sr * 19 / 10
        composer.onEvent(heard(from = 42L, frame = arrived))
        val notes = run(composer, ticks = 10, from = start).notes.filter { it.node == 42L }
        val ttlFrames = (Ornaments.TTL_SECONDS * sr).toLong()
        assertTrue(notes.isNotEmpty(), "the text made no sound")
        val late = notes.map { it.atFrame - arrived }.filter { it > ttlFrames }
        assertTrue(late.isEmpty(), "sounds past the ttl at $late frames after arrival")
    }

    // Design: the Clap band runs 650 to 4200 Hz, and nodes spread across all of it at a neutral wood.
    @Test
    fun `node band centres spread across the whole band`() {
        val hz = (1L..200L).map { FireplacePatterns.bandHz(Voice.Clap, it, wood = 1.0) }
        assertTrue(hz.all { it in 650.0..4200.0 }, "outside the band: ${hz.filter { it !in 650.0..4200.0 }}")
        assertTrue(hz.min() < 900.0 && hz.max() > 3000.0, "centres span only ${hz.min()}..${hz.max()} Hz")
    }

    // Design: role picks the class family and hardware the member inside it, so each role maps to its own classes.
    @Test
    fun `a node role picks its family and its hardware picks the member`() {
        val composer = FireplaceComposer(seed = 6L, sampleRate = sr)
        run(composer, ticks = 5)
        val roles = mapOf(
            "ROUTER" to NodeKind.Router,
            "REPEATER" to NodeKind.Repeater,
            "TRACKER" to NodeKind.Tracker,
            "SENSOR" to NodeKind.Sensor,
            "CLIENT_BASE" to NodeKind.Base,
            "CLIENT" to NodeKind.Client,
        )
        var n = 0L
        var frame = 5 * tick
        for ((role, kind) in roles) {
            for (hw in listOf("HELTEC_V3", "TBEAM", "RAK4631")) {
                n++
                composer.onEvent(MeshEvent.NodeSeen(n, null, null, false, atMillis = 0L, role = role, hardware = hw))
                composer.onEvent(heard(n, frame, PacketKind.Position))
                val voice = composer.advance(frame, lookahead, moment(frame)).notes.single { it.node == n }.voice
                assertTrue(voice in FireplacePatterns.family(kind), "$role $hw gave $voice")
                assertEquals(NodeTimbre.pick(FireplacePatterns.family(kind), hw, n), voice)
                // A second apart keeps the smoothed rate under the thinning limit, so every packet sounds.
                frame += 10 * tick
            }
        }
    }

    // Design: the fire is laid with the day's wood and the wood changes only at a knock, so a packet pitches from the
    // day's wood before the first knock and keeps it when the weekday turns at midnight.
    @Test
    fun `a packet pitches from the wood in the grate and not the next wood`() {
        val emitter = FireplaceEmitter(NodeRegistry(), Rng(1L), sr)
        emitter.hearth.woodTarget = 0.8
        val notes = ArrayList<NoteEvent>()
        emitter.hearth.emit(0L, 1L, crackleRate = 0.0, notes = notes)
        notes.clear()
        emitter.emitPacket(1L, heard(from = 7L, frame = 1L, kind = PacketKind.Position), Voice.Clap, 0L, notes)
        assertEquals(FireplacePatterns.bandHz(Voice.Clap, 7L, wood = 0.8), notes.single().pitchHz, 1e-9)
        emitter.hearth.woodTarget = 1.3
        notes.clear()
        emitter.emitPacket(2L, heard(from = 7L, frame = 2L, kind = PacketKind.Position), Voice.Clap, 0L, notes)
        assertEquals(FireplacePatterns.bandHz(Voice.Clap, 7L, wood = 0.8), notes.single().pitchHz, 1e-9)
    }

    // Design: encrypted traffic is the draught alone and lights no ember.
    @Test
    fun `encrypted packets sound as pitchless draught without lighting an ember`() {
        val composer = FireplaceComposer(seed = 8L, sampleRate = sr)
        run(composer, ticks = 10)
        composer.onEvent(heard(from = 99L, frame = 10 * tick, kind = PacketKind.Encrypted))
        val notes = composer.advance(10 * tick, lookahead, moment(10 * tick)).notes.filter { it.node == 99L }
        assertTrue(notes.isNotEmpty() && notes.all { it.voice == Voice.Breath })
        assertEquals(0, composer.embers.size)
    }

    // Design: status has no key or mode and a headline that is never blank, which the HUD would fall back from.
    @Test
    fun `status has a blank key and mode and a fire headline without a tempo`() {
        val composer = FireplaceComposer(seed = 3L, sampleRate = sr)
        run(composer, ticks = 10)
        composer.onEvent(MeshEvent.NodeSeen(42L, "Node", null, true, atMillis = 0L))
        val status = composer.statusAt(10 * tick, moment(10 * tick))
        assertEquals("", status.key)
        assertEquals("", status.mode)
        assertTrue(status.headline in setOf("Low fire", "Steady fire", "Roaring fire"), status.headline)
        assertEquals("1 ember", status.section)
    }

    // Design: embers cool by time, so the count and the texture fall away without packets.
    @Test
    fun `embers cool with time until the count reaches zero`() {
        val composer = FireplaceComposer(seed = 3L, sampleRate = sr)
        run(composer, ticks = 10)
        composer.onEvent(heard(from = 42L, frame = 10 * tick))
        run(composer, ticks = 2, from = 10 * tick)
        assertEquals(1, composer.embers.size)
        run(composer, ticks = 4800, from = 12 * tick)
        assertEquals(0, composer.embers.size)
        assertEquals("0 embers", composer.statusAt(0L, moment(0L)).section)
    }

    // Design: a limited sender, or one thinned out by the rate rule, sounds nothing for its node, text or not.
    @Test
    fun `a limited or thinned sender produces no node notes`() {
        val limited = FireplaceComposer(seed = 7L, sampleRate = sr)
        run(limited, ticks = 10)
        repeat(20) { limited.onEvent(heard(from = 5L, frame = 10 * tick, limited = true)) }
        assertTrue(run(limited, ticks = 20, from = 10 * tick).notes.none { it.node == 5L })

        // Many senders push the smoothed rate far past the thin limit, so most of one text stream is thinned away.
        val busy = FireplaceComposer(seed = 7L, sampleRate = sr)
        run(busy, ticks = 10)
        val kept = ArrayList<NoteEvent>()
        var frame = 10 * tick
        repeat(100) {
            repeat(30) { s -> busy.onEvent(heard(from = 1000L + s, frame = frame)) }
            busy.onEvent(heard(from = 5L, frame = frame))
            kept += busy.advance(frame, lookahead, moment(frame)).notes.filter { it.node == 5L }
            frame += tick
        }
        assertTrue(kept.size < 30, "the thinned sender sounded ${kept.size} times in 100 packets")
    }

    // Design: a node with no name, position, or hops sounds at centre pan and mid velocity, without a crash.
    @Test
    fun `a nameless placeless node pops at centre pan and mid velocity`() {
        val composer = FireplaceComposer(seed = 5L, sampleRate = sr)
        run(composer, ticks = 20)
        val e = MeshEvent.PacketHeard(
            77L,
            PacketKind.Position,
            null,
            null,
            null,
            false,
            atMillis = 20 * tick * 1000 / sr,
        )
        composer.onEvent(e)
        val note = composer.advance(20 * tick, lookahead, moment(20 * tick)).notes.single { it.node == 77L }
        val mid = (Ornaments.velocityFor(-20f) + Ornaments.velocityFor(10f)) / 2 * FireplacePatterns.PACKET_VEL_SCALE
        assertEquals(0f, note.pan)
        assertEquals(mid, note.velocity, 1e-4f)
        assertTrue(note.azimuth.isNaN())
    }

    @Test
    fun `the same seed and events give the same notes`() {
        fun play(): List<NoteEvent> {
            val c = FireplaceComposer(seed = 9L, sampleRate = sr)
            return run(c, ticks = 300) { frame ->
                if (frame % (7 * tick) == 0L) c.onEvent(heard(from = frame / tick, frame = frame))
            }.notes
        }
        assertEquals(play(), play())
    }
}
