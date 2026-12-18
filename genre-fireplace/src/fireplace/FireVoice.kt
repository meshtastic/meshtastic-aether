package org.meshtastic.aether.fireplace

import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Ornaments
import org.meshtastic.aether.music.Voice
import org.meshtastic.aether.synth.BinauralPanner
import org.meshtastic.aether.synth.Listener
import org.meshtastic.aether.synth.Rng
import org.meshtastic.aether.synth.SpeakerPanner
import org.meshtastic.aether.synth.clamp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val PAN_TO_ANGLE = PI.toFloat() / 4f
private const val MAX_HZ_SHARE = 0.45
private const val MIN_HZ = 40.0
private const val MAX_VELOCITY = 1.5f

// Gain at velocity one for each class, set so a note's peak sits where the fire's mix wants it.
private const val TICK_GAIN = 0.75f
private const val SNAP_GAIN = 0.5f
private const val POP_GAIN = 0.95f
private const val CRACK_GAP_SEC = 0.018

// Log knock: a wood thunk.
private const val KNOCK_BODY_TIMES = 2.2
private const val KNOCK_CLICK_TIMES = 13.0
private const val KNOCK_BODY_DECAY_SEC = 0.06
private const val KNOCK_BRIGHT_FLOOR = 0.3f
private const val KNOCK_BODY_SHARE = 6f
private const val KNOCK_GAIN = 3f

// Settle thump: a heavier, lower thunk.
private const val THUMP_BODY_TIMES = 1.2
private const val THUMP_CLICK_TIMES = 14.0
private const val THUMP_BODY_DECAY_SEC = 0.12
private const val THUMP_BRIGHT = 0.5f
private const val THUMP_BODY_SHARE = 14f
private const val THUMP_GAIN = 1.7f

private const val HISS_GAIN = 0.9f
private const val DRAUGHT_GAIN = 7f

/** A crackle note this long or shorter is a tick, one up to [SNAP_MAX_HOLD_SEC] a snap, and a longer one a pop. */
internal const val TICK_MAX_HOLD_SEC = 0.025
internal const val SNAP_MAX_HOLD_SEC = 0.06

/**
 * One of [FireSynth]'s voices: a fire sound by class (crackle, tick, resin crack, log knock, settle thump, sap hiss, or
 * the draught), placed on the speakers by the note's pan or azimuth as the step synth places its voices. Allocates
 * nothing after construction; the filters inject their own denormal floor.
 */
internal class FireVoice(private val sampleRate: Int, seed: Int, private val panner: SpeakerPanner) {
    private val rng = Rng(seed)
    private val snap = Snap(sampleRate, rng)
    private val thunk = Thunk(sampleRate, rng)

    val binaural = BinauralPanner(sampleRate)
    val gains = FloatArray(panner.layout.channels)

    var kind: Voice = Voice.Clap
        private set
    var active = false
        private set

    /** Frames since the note began. */
    var age = 0L
        private set
    var panLeft = 1f
        private set
    var panRight = 1f
        private set
    var lateral = 0f
        private set
    var send = 0f
        private set

    private var gain = 0f
    private var endAt = 0L
    private var secondAt = -1L
    private var secondHz = 0.0
    private val sap = SapHiss(sampleRate, rng)
    private val draught = Draught(sampleRate, rng)

    /** Starts [note]; false when nothing can sound (not finite). */
    fun begin(note: NoteEvent): Boolean {
        val v = note.velocity
        if (v != v) return false
        val heading = Listener.heading
        val pan = clamp(Listener.turnedPan(note.pan, note.azimuth, heading), -1f, 1f)
        val angle = (pan + 1f) * PAN_TO_ANGLE
        panLeft = cos(angle)
        panRight = sin(angle)
        lateral = (pan / Ornaments.MAX_PAN).coerceIn(-1f, 1f)
        panner.gains(Listener.turnedAzimuth(note.azimuth, heading), pan, gains)
        binaural.reset()
        send = clamp(note.reverbSend, 0f, 1f)
        kind = note.voice
        age = 0L
        secondAt = -1L
        val hz = clamp(note.pitchHz, MIN_HZ, sampleRate * MAX_HZ_SHARE)
        val level = clamp(v, 0f, MAX_VELOCITY)
        when (kind) {
            Voice.HiHatClosed -> beginSnap(SnapKind.Tick, hz, level * TICK_GAIN)

            Voice.Snare -> {
                beginSnap(SnapKind.Snap, hz, level * SNAP_GAIN)
                secondAt = (CRACK_GAP_SEC * sampleRate).toLong()
                secondHz = hz
                endAt += secondAt
            }

            Voice.Perc -> {
                gain = level * KNOCK_GAIN
                val bright = KNOCK_BRIGHT_FLOOR + (1f - KNOCK_BRIGHT_FLOOR) * clamp(note.brightness, 0f, 1f)
                endAt = thunk.begin(
                    hz * KNOCK_BODY_TIMES,
                    KNOCK_BODY_DECAY_SEC,
                    hz * KNOCK_CLICK_TIMES,
                    bright,
                    KNOCK_BODY_SHARE,
                )
            }

            Voice.Kick -> {
                gain = level * THUMP_GAIN
                endAt = thunk.begin(
                    hz * THUMP_BODY_TIMES,
                    THUMP_BODY_DECAY_SEC,
                    hz * THUMP_CLICK_TIMES,
                    THUMP_BRIGHT,
                    THUMP_BODY_SHARE,
                )
            }

            Voice.HiHatOpen -> {
                gain = level * HISS_GAIN
                endAt = sap.begin(hz)
            }

            Voice.Breath -> {
                gain = level * DRAUGHT_GAIN
                endAt = draught.begin()
            }

            else -> beginCrackle(hz, level, note.durationFrames.toDouble() / sampleRate)
        }
        active = true
        return true
    }

    private fun beginCrackle(hz: Double, level: Float, holdSec: Double) {
        when {
            holdSec <= TICK_MAX_HOLD_SEC -> beginSnap(SnapKind.Tick, hz, level * TICK_GAIN)
            holdSec <= SNAP_MAX_HOLD_SEC -> beginSnap(SnapKind.Snap, hz, level * SNAP_GAIN)
            else -> beginSnap(SnapKind.Pop, hz, level * POP_GAIN)
        }
    }

    private fun beginSnap(snapKind: SnapKind, hz: Double, g: Float) {
        gain = g
        endAt = snap.begin(snapKind, hz)
    }

    /** Writes [n] samples of the voice into [out], silence once it has ended. */
    fun render(n: Int, out: FloatArray) {
        for (i in 0 until n) {
            if (!active) {
                out[i] = 0f
                continue
            }
            out[i] = next()
            age++
            if (age >= endAt) active = false
        }
    }

    private fun next(): Float = when (kind) {
        Voice.Perc, Voice.Kick -> thunk.next() * gain

        Voice.HiHatOpen -> sap.next(age) * gain

        Voice.Breath -> draught.next(age) * gain

        Voice.Snare -> {
            if (age == secondAt) snap.begin(SnapKind.Snap, secondHz)
            snap.next() * gain
        }

        else -> snap.next() * gain
    }

    /** How loud the voice still is, for choosing which to take over. */
    val loudness: Float get() = if (active) gain * (1f - age.toFloat() / endAt).coerceAtLeast(0f) else 0f
}
