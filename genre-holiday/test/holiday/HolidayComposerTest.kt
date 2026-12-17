package org.meshtastic.aether.holiday

import org.meshtastic.aether.mesh.ConnectionState
import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.music.ComposerOptions
import org.meshtastic.aether.music.ControlEvent
import org.meshtastic.aether.music.LocalMoment
import org.meshtastic.aether.music.Mode
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Ornaments
import org.meshtastic.aether.music.Theory
import org.meshtastic.aether.music.Voice
import org.meshtastic.aether.music.keyNameFor
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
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
        before: (Long) -> Unit = {},
    ): Pair<List<NoteEvent>, List<ControlEvent>> {
        val notes = ArrayList<NoteEvent>()
        val controls = ArrayList<ControlEvent>()
        var frame = from
        repeat(ticks) {
            before(frame)
            val out = composer.advance(frame, lookahead, moment(frame))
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
                    val p = MeshEvent.PacketHeard(
                        frame / tick + 1L,
                        PacketKind.Text,
                        4f,
                        -85,
                        1,
                        false,
                        frame * 1000L / sr,
                    )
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
            val f = (4 + 8 * n) * tick
            composer.onEvent(MeshEvent.NodeSeen(n, null, null, false, 0L, role = "REPEATER", hardware = "HELTEC_V3"))
            composer.onEvent(MeshEvent.PacketHeard(n, PacketKind.Text, 5f, -80, 0, false, f * 1000L / sr))
            run(composer, ticks = 8, from = f).first.first { it.node == n }.voice
        }
        assertEquals(1, voices.toSet().size)
        assertTrue(voices.first() in HolidayFamily.Vibes.voices)
    }

    @Test
    fun `encrypted packets sound as pitchless breath`() {
        val composer = HolidayComposer(seed = 9L, sampleRate = sr)
        run(composer, ticks = 4)
        composer.onEvent(MeshEvent.PacketHeard(55L, PacketKind.Encrypted, 2f, -90, 1, false, 2000L))
        val notes = run(composer, ticks = 4, from = 4 * tick).first.filter { it.node == 55L }
        assertTrue(notes.isNotEmpty())
        assertTrue(notes.all { it.voice == Voice.Breath && abs(it.pitchHz - Ornaments.BREATH_HZ) < 1e-6 })
    }

    @Test
    fun `an unknown node with null metadata sounds cleanly at center pan and mid velocity`() {
        val composer = HolidayComposer(seed = 11L, sampleRate = sr)
        run(composer, ticks = 4)
        composer.onEvent(MeshEvent.NodeSeen(77L, null, null, false, 0L))
        composer.onEvent(MeshEvent.PacketHeard(77L, PacketKind.Position, null, null, null, false, 2000L))
        val notes = run(composer, ticks = 4, from = 4 * tick).first.filter { it.node == 77L }
        assertTrue(notes.isNotEmpty())
        val first = notes.first()
        assertEquals(0f, first.pan, 1e-5f)
        assertTrue(first.velocity in 0.1f..Ornaments.MAX_VELOCITY.toFloat(), "velocity ${first.velocity}")
        assertTrue(first.pitchHz.isFinite() && first.pitchHz > 0.0)
    }

    @Test
    fun `a node that leaves before its welcome plays is never welcomed`() {
        val composer = HolidayComposer(seed = 41L, sampleRate = sr)
        run(composer, ticks = 4)
        val baseMs = 4 * tick * 1000L / sr
        composer.onEvent(MeshEvent.NodeSeen(700L, null, null, true, baseMs, role = "CLIENT"))
        composer.onEvent(MeshEvent.NodeSeen(701L, null, null, true, baseMs, role = "CLIENT"))
        composer.onEvent(MeshEvent.NodeGone(700L, baseMs))
        val notes = run(composer, ticks = 8, from = 4 * tick).first
        assertTrue(notes.any { it.node == 701L }, "the node that stayed was not welcomed")
        assertTrue(notes.none { it.node == 700L }, "a departed node was welcomed")
    }

    @Test
    fun `the status names a pentatonic mode in words and is reused until something changes`() {
        val composer = HolidayComposer(seed = 43L, sampleRate = sr)
        val at = LocalMoment(dayOfWeek = 3, minuteOfDay = 720, epochMillis = 0L)
        assertSame(composer.statusAt(0L, at), composer.statusAt(0L, at))
        assertEquals("major pentatonic", HolidayModes.label(Mode.MajorPentatonic))
        assertEquals("dorian", HolidayModes.label(Mode.Dorian))
    }

    @Test
    fun `warmup suppresses packets and welcome chimes`() {
        val composer = HolidayComposer(seed = 17L, sampleRate = sr)
        composer.onEvent(MeshEvent.Connection(ConnectionState.WarmingUp, atMillis = 0L))
        composer.onEvent(
            MeshEvent.NodeSeen(10L, "Tree", GeoPoint(45.0, -93.0), firstThisSession = true, atMillis = 100L),
        )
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

    @Test
    fun `no node of any role sounds in the trio's own piano or bass`() {
        val band = setOf(Voice.Mallet, Voice.Pad, Voice.Stab, Voice.Choir, Voice.Bowed, Voice.Sub, Voice.Drone)
        val roles = listOf("CLIENT", "CLIENT_MUTE", "CLIENT_BASE", "ROUTER", "ROUTER_LATE", "REPEATER", "TRACKER", null)
        val hardware = listOf("HELTEC_V3", "TBEAM", "RAK4631", "T_ECHO", "STATION_G2", "PORTDUINO", null)
        val composer = HolidayComposer(seed = 29L, sampleRate = sr)
        run(composer, ticks = 4)
        var node = 1000L
        for (role in roles) {
            for (hw in hardware) {
                composer.onEvent(MeshEvent.NodeSeen(node++, null, null, false, 0L, role = role, hardware = hw))
            }
        }
        val (notes, _) = run(composer, ticks = 160, from = 4 * tick) { frame ->
            val n = 1000L + (frame / tick) % (node - 1000L)
            composer.onEvent(MeshEvent.PacketHeard(n, PacketKind.Position, 5f, -80, 0, false, frame * 1000L / sr))
        }
        val nodeNotes = notes.filter { it.node != null }
        assertTrue(nodeNotes.size > 20, "only ${nodeNotes.size} node notes")
        assertTrue(
            nodeNotes.none { it.voice in band },
            "${nodeNotes.filter { it.voice in band }.map { it.voice }.toSet()}",
        )
    }

    @Test
    fun `a broker's endless new nodes are welcomed at most once a bar`() {
        val composer = HolidayComposer(seed = 31L, sampleRate = sr)
        run(composer, ticks = 4)
        var node = 5000L
        val seconds = 30
        val (notes, _) = run(composer, ticks = seconds * 4, from = 4 * tick) { frame ->
            repeat(5) {
                composer.onEvent(MeshEvent.NodeSeen(node++, null, null, true, frame * 1000L / sr, role = "CLIENT"))
            }
        }
        val welcomes = notes.count { it.node != null }
        // A bar is four beats; at the fastest swing tempo, 104 BPM, 30 s holds under 14 of them.
        val bars = seconds * 104.0 / 60 / BEATS_PER_BAR
        assertTrue(welcomes in 1..(bars.toInt() + 1), "$welcomes welcomes in $seconds s")
    }

    @Test
    fun `a burst of packets plays one node note to a step`() {
        val composer = HolidayComposer(seed = 37L, sampleRate = sr)
        run(composer, ticks = 4)
        val baseMs = 4 * tick * 1000L / sr
        for (i in 0 until 4) composer.onEvent(MeshEvent.NodeSeen(900L + i, null, null, true, baseMs))
        for (i in 0 until 60) {
            composer.onEvent(MeshEvent.PacketHeard(200L + i, PacketKind.Encrypted, 3f, -85, 0, false, baseMs + i))
        }
        val (notes, _) = run(composer, ticks = 8, from = 4 * tick)
        val nodeNotes = notes.filter { it.node != null }.map { it.atFrame }
        assertTrue(notes.count { it.voice == Voice.Breath } >= 2, "only ${nodeNotes.size} node notes")
        assertTrue(notes.any { it.node != null && it.voice != Voice.Breath }, "no welcome played")
        assertEquals(nodeNotes.size, nodeNotes.toSet().size, "two node notes shared a step")
    }

    private val timekeepers = setOf(Voice.HiHatOpen, Voice.HiHatClosed, Voice.Snare, Voice.Kick, Voice.Sub)

    /** The fermata's long ride ring, [atFrame] to its end; the swing ride's dings are two steps long. */
    private fun fermatas(notes: List<NoteEvent>) = notes
        .filter { it.node == null && it.voice == Voice.HiHatOpen && it.durationFrames > 2L * sr }
        .map { it.atFrame until it.atFrame + it.durationFrames }

    @Test
    fun `the trio keeps time through every bar of a tune but the fermata`() {
        val composer = HolidayComposer(seed = 37L, sampleRate = sr)
        val (notes, _) = run(composer, ticks = 600 * 4)
        val held = fermatas(notes)
        assertTrue(held.size >= 2, "only ${held.size} fermatas in ten minutes")
        val onsets = notes.filter { it.node == null && it.voice in timekeepers }.map { it.atFrame }.distinct().sorted()
        // Two beats at the slowest tempo, 84 BPM, is 1.43 s; a bar at the fastest, 104 BPM, is 2.31 s.
        val gaps = onsets.zipWithNext().filter { (a, b) -> b - a > 2L * sr && held.none { a in it } }
        assertTrue(
            gaps.isEmpty(),
            "pulse lost for ${gaps.map { (a, b) -> "${(b - a) * 1000 / sr} ms at ${a / sr} s" }}",
        )
    }

    @Test
    fun `no node note plays over the fermata's held last chord`() {
        val composer = HolidayComposer(seed = 41L, sampleRate = sr)
        val (notes, _) = run(composer, ticks = 600 * 4) { frame ->
            val ms = frame * 1000L / sr
            val n = 300L + (frame / tick) % 40L
            composer.onEvent(MeshEvent.NodeSeen(10_000L + frame / tick, null, null, true, ms))
            composer.onEvent(MeshEvent.PacketHeard(n, PacketKind.Text, 5f, -80, 0, false, ms))
        }
        val held = fermatas(notes)
        assertTrue(held.size >= 2, "only ${held.size} fermatas")
        val nodeNotes = notes.filter { it.node != null }
        assertTrue(nodeNotes.size > 100, "only ${nodeNotes.size} node notes")
        // Node notes and the piano's quotes of a text message alike; the held chord itself starts on the ring.
        val over = notes.filter { n ->
            (n.node != null || n.voice == Voice.Mallet) && held.any { n.atFrame in it && n.atFrame != it.first }
        }
        assertTrue(
            over.isEmpty(),
            "${over.size} notes over a fermata, at ${over.map { "${it.voice} ${it.atFrame / sr}" }}",
        )
    }
}
