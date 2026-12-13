package org.meshtastic.aether.holiday

import org.meshtastic.aether.mood.MoodSnapshot
import org.meshtastic.aether.music.Day
import org.meshtastic.aether.music.LocalMoment
import org.meshtastic.aether.music.NodeFade
import org.meshtastic.aether.music.NodeRegistry
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Voice
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class HolidayLicksTest {
    @Test
    fun `every lick slot leaves room for the whole cell in its bar`() {
        assertTrue(LICK_SLOTS.size >= 2)
        for (slot in LICK_SLOTS) {
            assertTrue(slot % STEPS_PER_BAR + LICK_SPAN <= STEPS_PER_BAR, "slot $slot runs past its bar line")
        }
    }

    @Test
    fun `a lick does not decay on a loop where its slot did not come up`() {
        val sr = 48_000
        val score = HolidayScore(sr, 1L, false)
        val licks = HolidayLicks(sr, score, NodeRegistry())
        val day = Day.at(LocalMoment(dayOfWeek = 3, minuteOfDay = 720, epochMillis = 0L))
        val stepFrames = score.stepFramesFor(NEUTRAL_BPM)
        val ppm = 600.0
        val loops = 3
        licks.claim(7L, Voice.Bell)
        val notes = ArrayList<NoteEvent>()
        for (bar in 0 until loops * 2) {
            score.beginBar(0L, day, MoodSnapshot.NEUTRAL, ArrayList())
            licks.newBar()
            for (step in 0 until STEPS_PER_BAR) licks.emit(0L, stepFrames, bar, step, ppm, notes)
        }
        // One decay per loop: the lick's slot comes up once in each two-bar loop.
        val decay = NodeFade.decay(0.72f, 0.12f, 2 * STEPS_PER_BAR * stepFrames / sr, ppm)
        val energy = assertNotNull(licks.energyOf(7L))
        assertEquals(decay.toDouble().pow(loops).toFloat(), energy, 1e-4f)
    }
}
