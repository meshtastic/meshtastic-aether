package org.meshtastic.aether.music

/**
 * Sends a step-sequenced genre's tempo to MIDI outputs, which carry it as a tempo and a clock: once when the groove
 * starts and once each time it changes, on the first step of the bar it takes effect.
 */
class TempoSender {
    private var sent = 0.0

    /** At step [stepInBar] of a bar (the bar starts at [frame] when it is 0), sends [bpm] if it moved. */
    fun atStep(stepInBar: Int, frame: Long, bpm: Double, controls: MutableList<ControlEvent>) {
        if (stepInBar != 0 || bpm == sent) return
        controls += ControlEvent.SetTempo(frame, bpm)
        sent = bpm
    }
}
