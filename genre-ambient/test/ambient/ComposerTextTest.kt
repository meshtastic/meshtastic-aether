package org.meshtastic.aether.ambient

import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.music.ControlEvent
import org.meshtastic.aether.music.LocalMoment
import org.meshtastic.aether.music.Theory
import org.meshtastic.aether.music.Voice
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ComposerTextTest : ComposerTestBase() {

    @Test
    fun `a text message triggers a phrase now and a chord change once forty five seconds have passed`() {
        val c = malletComposer(11L, sr)
        val before = c.drive(0, 20)
        val chordBefore = c.chord
        c.onEvent(heard(9L, PacketKind.Text, atMs = t0 + 20_000))
        val phrase = c.drive(20L * sr, 6)
        assertEquals(
            chordBefore.rootStep,
            c.chord.rootStep,
            "the chord changed inside forty five seconds of the last one",
        )
        assertTrue(phrase.notes.count { it.node == 9L && it.voice == Voice.Mallet } >= 3)
        assertTrue(before.notes.none { it.node == 9L })
        val after = c.drive(26L * sr, 44)
        assertNotEquals(chordBefore.rootStep, c.chord.rootStep)
        assertTrue(after.controls.filterIsInstance<ControlEvent.SetTexture>().isNotEmpty())
    }

    private fun Composer.driveTexts(
        seconds: Int,
        everyMs: Long,
        from: (Long) -> LocalMoment = ::moment,
    ): Pair<Run, List<Long>> {
        val run = Run()
        val changes = ArrayList<Long>()
        var fed = t0
        var f = 0L
        while (f < seconds.toLong() * sr) {
            val now = from(f).epochMillis
            while (fed + everyMs <= now) {
                fed += everyMs
                onEvent(heard(9L, PacketKind.Text, atMs = fed))
            }
            val before = chord
            val out = advance(f, lookahead, from(f))
            run.notes += out.notes
            run.controls += out.controls
            if (chord !== before) changes += out.controls.minOf { it.atFrame }
            f += step
        }
        return run to changes
    }

    @Test
    fun `thirty texts in one minute never leave more than one chord sounding at any frame`() {
        val (run, changes) = malletComposer(21L, sr).driveTexts(60, 2000)
        assertTrue(changes.size in 1..2, "chord changed at $changes")
        val bed = run.notes.filter { it.voice in bedVoices }
        assertEquals(1, maxSounding(bed.filter { it.voice == Voice.Drone }))
        for (change in changes) {
            val spanning = bed.filter { it.atFrame < change && it.atFrame + it.durationFrames > change }
            assertTrue(spanning.isEmpty(), "${spanning.size} notes of the old chord sound past the change at $change")
        }
        assertTrue(maxSounding(bed) <= 9, "${maxSounding(bed)} bed notes sound at once")
    }

    // Regression: every text asked for a chord change, so a mesh with constant texts changed chord every minute.
    @Test
    fun `texts every second move the chord once and then leave it to its own pace`() {
        val (_, changes) = malletComposer(22L, sr).driveTexts(300, 1000)
        // The opening chord, then the first text's change once forty five seconds have passed.
        assertEquals(0L, changes[0])
        assertTrue(
            changes[1] in 45L * sr..80L * sr,
            "the first text moved the chord at ${changes[1] / sr.toDouble()} s",
        )
        // A chord's own duration is two to eight minutes.
        changes.drop(
            1,
        ).zipWithNext().forEach { (a, b) ->
            assertTrue(
                b - a >= 120L * sr,
                "changes ${(b - a) / sr.toDouble()} s apart",
            )
        }
    }

    @Test
    fun `a text asks for a chord change only when it ends five minutes without texts`() {
        val lull = TextLull()
        val minute = 60_000L
        assertTrue(lull.endedBy(t0), "the first text of a session")
        assertFalse(lull.endedBy(t0 + 5 * minute - 1))
        // The lull runs from the last text heard, not from the last one that moved the chord.
        assertFalse(lull.endedBy(t0 + 9 * minute))
        assertTrue(lull.endedBy(t0 + 14 * minute))
    }

    // Regression: a node posting a text every 4.2 s held the text lull open, so nobody else's text moved the chord.
    @Test
    fun `limited texts do not hold the text lull open`() {
        val c = malletComposer(23L, sr)
        c.drive(0, 20)
        c.onEvent(heard(9L, PacketKind.Text, atMs = t0 + 20_000))
        val run = c.drive(20L * sr, 60)
        var at = 80_000L
        while (at < 400_000L) {
            c.onEvent(heard(9L, PacketKind.Text, atMs = t0 + at).copy(limited = true))
            c.drive(at * sr / 1000, 4, run)
            at += 4_000L
        }
        val before = c.chord
        c.onEvent(heard(5L, PacketKind.Text, atMs = t0 + 400_000))
        c.drive(400L * sr, 90, run)
        assertTrue(c.chord !== before, "the first unlimited text in six minutes moved no chord")
    }

    // Regression: every text was kept above the thinning rate, where other packets are sampled.
    @Test
    fun `texts thin to a sample like any packet above four packets a second`() {
        val c = malletComposer(11L, sr)
        val run = c.drive(0, 2)
        // Twenty texts a second for ten seconds, each from its own node: a fifth are kept once the rate settles.
        for (i in 0 until 200) {
            c.onEvent(heard(1000L + i, PacketKind.Text, atMs = t0 + 2_000 + i * 50L, hops = 0))
            if (i % 5 == 4) {
                val f = 2L * sr + (i / 5) * step
                run.notes += c.advance(f, lookahead, moment(f)).notes
            }
        }
        c.drive(12L * sr, 4, run)
        val sounded = run.notes.mapNotNull { it.node }.filter { it >= 1000L }.toSet().size
        assertTrue(sounded in 20..80, "$sounded of 200 texts sounded")
    }

    // Regression: texts skipped thinning and always played a phrase, so they made a third of a busy mesh's notes.
    @Test
    fun `a text heard at four packets a second is one note like any packet`() {
        fun notesFrom(kind: PacketKind): Int {
            val c = malletComposer(11L, sr)
            c.drive(0, 2)
            // Eight packets in the same instant read as four a second over the two second window.
            for (node in 1L..7L) c.onEvent(heard(node, PacketKind.Position, atMs = t0 + 2_000, hops = 0))
            c.onEvent(heard(9L, kind, atMs = t0 + 2_000, hops = 0))
            return c.drive(2L * sr, 8).notes.count { it.node == 9L }
        }
        val text = notesFrom(PacketKind.Text)
        assertTrue(text >= 1)
        assertEquals(notesFrom(PacketKind.Telemetry), text)
    }

    @Test
    fun `the day's key changes once and only on a chord boundary with no glide`() {
        val sunday = Theory.C3_HZ * 2.0.pow(5.0 / 12)
        val monday = Theory.C3_HZ
        fun at(f: Long): LocalMoment {
            val minutes = 1435 + (f / sr) / 60
            val epoch = t0 + f * 1000 / sr
            return if (minutes < 1440) {
                LocalMoment(
                    7,
                    minutes.toInt(),
                    epoch,
                )
            } else {
                LocalMoment(1, (minutes - 1440).toInt(), epoch)
            }
        }
        val (run, changes) = malletComposer(23L, sr).driveTexts(15 * 60, Long.MAX_VALUE / 4, ::at)
        val textures = run.controls.filterIsInstance<ControlEvent.SetTexture>()
        assertTrue(
            textures.all { it.texture.rootHz == sunday || it.texture.rootHz == monday },
            "a glide value reached the synth",
        )
        val firstMonday = textures.first { it.texture.rootHz == monday }.atFrame
        assertTrue(
            textures.filter { it.atFrame >= firstMonday }.all { it.texture.rootHz == monday },
            "the key went back",
        )
        assertTrue(
            firstMonday in 300L * sr..321L * sr,
            "key changed at ${firstMonday / sr.toDouble()} s, midnight is 300 s",
        )
        assertTrue(firstMonday in changes, "the key changed away from a chord change")
        val spanning = run.notes.filter {
            it.voice in bedVoices && it.atFrame < firstMonday && it.atFrame + it.durationFrames > firstMonday
        }
        assertTrue(spanning.isEmpty(), "${spanning.size} Sunday notes sound into Monday")
    }

    @Test
    fun `chords do not change without a text inside two minutes`() {
        val c = malletComposer(11L, sr)
        c.drive(0, 5)
        val root = c.chord.rootStep
        val voicing = c.chord.voicing
        c.drive(5L * sr, 100)
        assertEquals(root, c.chord.rootStep)
        assertEquals(voicing, c.chord.voicing)
    }
}
