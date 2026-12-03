package org.meshtastic.aether.holiday

import org.meshtastic.aether.mesh.ConnectionState
import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.music.ComposerOptions
import org.meshtastic.aether.music.ControlEvent
import org.meshtastic.aether.music.LocalMoment
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Ornaments
import org.meshtastic.aether.music.Theory
import org.meshtastic.aether.music.Voice
import org.meshtastic.aether.music.keyNameFor
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HolidayComposerTest {
    private val sr = 48_000
    private val tick = sr / 4L
    private val lookahead = sr / 2L

    private fun moment(frame: Long, day: Int = 3, minute: Int = 720) =
        LocalMoment(dayOfWeek = day, minuteOfDay = minute, epochMillis = frame * 1000L / sr)

    private fun run(
        composer: HolidayComposer,
        ticks: Int,
        from: Long = 0L,
        day: Int = 3,
        minute: Int = 720,
        before: (Long) -> Unit = {},
    ): Pair<List<NoteEvent>, List<ControlEvent>> {
        val notes = ArrayList<NoteEvent>()
        val controls = ArrayList<ControlEvent>()
        var frame = from
        repeat(ticks) {
            before(frame)
            val out = composer.advance(frame, lookahead, moment(frame, day, minute))
            notes += out.notes
            controls += out.controls
            frame += tick
        }
        return notes to controls
    }

    @Test
    fun `genre metadata pairs Holiday with its matching visual`() {
        assertEquals("holiday", HolidayGenre.id)
        assertEquals("Holiday", HolidayGenre.name)
        assertEquals("holiday", HolidayGenre.suggestedVisual)
        assertFalse(HolidayGenre.experimental)
    }

    @Test
    fun `a silent mesh plays swung jazz piano walking bass and brushed drums`() {
        val composer = HolidayGenre.createComposer(
            seed = 1L,
            sampleRate = sr,
            options = ComposerOptions(pinFormFull = true),
        ) as HolidayComposer
        val (notes, controls) = run(composer, ticks = 40)
        val voices = notes.map { it.voice }.toSet()
        assertTrue(Voice.Sub in voices, "expected walking bass in $voices")
        assertTrue(Voice.Pad in voices, "expected left hand piano comping in $voices")
        assertTrue(Voice.Mallet in voices, "expected right hand piano melody in $voices")
        assertTrue(Voice.HiHatOpen in voices && Voice.HiHatClosed in voices, "expected swung ride in $voices")
        assertTrue(Voice.Snare in voices && Voice.Kick in voices, "expected brush snare and kick in $voices")
        assertTrue(controls.any { it is ControlEvent.SetTexture })
        assertTrue(controls.any { it is ControlEvent.SetTempo })
        assertTrue(composer.currentBpm in MIN_BPM..MAX_BPM)
        assertTrue(notes.all { it.node == null })
    }

    @Test
    fun `the same seed and events produce identical notes`() {
        fun play(): List<NoteEvent> {
            val c = HolidayComposer(seed = 7L, sampleRate = sr)
            return run(c, ticks = 30) { frame ->
                if (frame % (3 * tick) == 0L) {
                    val p = MeshEvent.PacketHeard(frame / tick + 1L, PacketKind.Text, 4f, -85, 1, false, frame * 1000L / sr)
                    c.onEvent(p)
                }
            }.first
        }
        assertEquals(play(), play())
    }

    @Test
    fun `node role selects a winter jazz family and hardware picks a stable voice`() {
        val composer = HolidayComposer(seed = 5L, sampleRate = sr)
        run(composer, ticks = 4)
        val voices = (1L..5L).map { n ->
            val f = (4 + n) * tick
            composer.onEvent(MeshEvent.NodeSeen(n, null, null, false, 0L, role = "REPEATER", hardware = "HELTEC_V3"))
            composer.onEvent(MeshEvent.PacketHeard(n, PacketKind.Text, 5f, -80, 0, false, f * 1000L / sr))
            val out = composer.advance(f, lookahead, moment(f))
            out.notes.first { it.node == n }.voice
        }
        assertEquals(1, voices.toSet().size)
        assertTrue(voices.first() in HolidayFamily.Vibes.voices)
    }

    @Test
    fun `encrypted packets sound as pitchless breath`() {
        val composer = HolidayComposer(seed = 9L, sampleRate = sr)
        run(composer, ticks = 4)
        composer.onEvent(MeshEvent.PacketHeard(55L, PacketKind.Encrypted, 2f, -90, 1, false, 2000L))
        val notes = composer.advance(4 * tick, lookahead, moment(4 * tick)).notes.filter { it.node == 55L }
        assertTrue(notes.isNotEmpty())
        assertTrue(notes.all { it.voice == Voice.Breath && abs(it.pitchHz - Ornaments.BREATH_HZ) < 1e-6 })
    }

    @Test
    fun `an unknown node with null metadata sounds cleanly at center pan and mid velocity`() {
        val composer = HolidayComposer(seed = 11L, sampleRate = sr)
        run(composer, ticks = 4)
        composer.onEvent(MeshEvent.NodeSeen(77L, null, null, false, 0L))
        composer.onEvent(MeshEvent.PacketHeard(77L, PacketKind.Position, null, null, null, false, 2000L))
        val notes = composer.advance(4 * tick, lookahead, moment(4 * tick)).notes.filter { it.node == 77L }
        assertTrue(notes.isNotEmpty())
        val first = notes.first()
        assertEquals(0f, first.pan, 1e-5f)
        assertTrue(first.velocity in 0.1f..Ornaments.MAX_VELOCITY.toFloat(), "velocity ${first.velocity}")
        assertTrue(first.pitchHz.isFinite() && first.pitchHz > 0.0)
    }

    @Test
    fun `a burst of 200 packets in one second stays within the slot cap and ttl`() {
        val composer = HolidayComposer(seed = 13L, sampleRate = sr)
        run(composer, ticks = 4)
        val baseFrame = 4 * tick
        val baseMs = baseFrame * 1000L / sr
        for (i in 0 until 200) {
            composer.onEvent(MeshEvent.PacketHeard(100L + i, PacketKind.Text, 3f, -85, 0, false, baseMs + i * 5L))
        }
        val out = composer.advance(baseFrame, lookahead, moment(baseFrame))
        val packetNotes = out.notes.filter { it.node != null }
        val maxFrame = baseFrame + lookahead + (Ornaments.TTL_SECONDS * sr).toLong()
        assertTrue(packetNotes.isNotEmpty())
        assertTrue(packetNotes.all { it.atFrame <= maxFrame }, "packet note queued past TTL")
        for (n in packetNotes) {
            val concurrent = packetNotes.count { it.atFrame <= n.atFrame && it.atFrame + it.durationFrames > n.atFrame }
            assertTrue(concurrent <= Ornaments.SLOT_CAP, "concurrent $concurrent exceeded ${Ornaments.SLOT_CAP}")
        }
    }

    @Test
    fun `warmup suppresses packets and welcome chimes`() {
        val composer = HolidayComposer(seed = 17L, sampleRate = sr)
        composer.onEvent(MeshEvent.Connection(ConnectionState.WarmingUp, atMillis = 0L))
        composer.onEvent(MeshEvent.NodeSeen(10L, "Tree", GeoPoint(45.0, -93.0), firstThisSession = true, atMillis = 100L))
        composer.onEvent(MeshEvent.PacketHeard(10L, PacketKind.Text, 5f, -80, 0, false, atMillis = 200L))
        val notes = composer.advance(0L, lookahead, moment(0L)).notes
        assertTrue(notes.none { it.node == 10L })
    }

    @Test
    fun `a rate limited sender plays no notes`() {
        val composer = HolidayComposer(seed = 19L, sampleRate = sr)
        run(composer, ticks = 4)
        composer.onEvent(MeshEvent.PacketHeard(88L, PacketKind.Text, 5f, -80, 0, false, 2000L, limited = true))
        val notes = composer.advance(4 * tick, lookahead, moment(4 * tick)).notes
        assertTrue(notes.none { it.node == 88L })
    }

    @Test
    fun `day rollover changes key cleanly and never picks locrian`() {
        val composer = HolidayComposer(seed = 23L, sampleRate = sr)
        val wed = composer.statusAt(0L, LocalMoment(dayOfWeek = 3, minuteOfDay = 1435, epochMillis = 0L))
        val thu = composer.statusAt(sr.toLong(), LocalMoment(dayOfWeek = 4, minuteOfDay = 5, epochMillis = 600_000L))
        assertEquals(keyNameFor(Theory.keySemitones(3).toDouble()), wed.key)
        assertEquals(keyNameFor(Theory.keySemitones(4).toDouble()), thu.key)
        assertTrue(wed.key != thu.key)
        assertTrue("BPM" in wed.headline)
        for (minute in 0 until 1440 step 60) {
            val st = composer.statusAt(0L, LocalMoment(dayOfWeek = 1, minuteOfDay = minute, epochMillis = 0L))
            assertTrue(st.mode != "Locrian", "Locrian appeared at minute $minute")
        }
    }
}
