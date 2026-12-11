# MIDI output

The desktop app can play the music to a MIDI output as well, for a software synth or a DAW: pick it under Settings > MIDI output, or name it at launch with `--midi NAME` (the output whose name is or contains NAME; `--midi-list` prints them). Each note keeps its just-intonation pitch: it goes out as the nearest key plus a pitch bend, on an MPE member channel that carries only that offset.

- The receiver needs MPE on channels 2 to 15 with a bend range of 48 semitones, which Aether sends when it opens the port.
- Drums, in the genres that have them, go out on channel 16 at their General MIDI drum keys, outside the MPE zone, so route channel 16 to a drum kit. With a bend range of 2 (a plain multi-channel receiver) the drums go to channel 10.
- A plain receiver also gets a General MIDI program on each channel by voice family (mallets and bells, harp and plucks, pads, Choir, Bowed strings, bass, stabs), so a General MIDI synth plays each with its own patch. MPE sends no program change: the zone is one instrument.
- Genres with a beat (Dub, Trance, Melodic House, Lo-Fi, Holiday) also send MIDI timing clock at their tempo, 24 pulses a beat and aligned to it, so a synth's arpeggiator or delay can follow. Aether never sends Start or Stop, so an external sequencer is not started. The `.mid` export carries the tempo in place of a clock, so a DAW's bars line up with the music.

Settings > MIDI output also holds:

- Play the built-in synth too: off by default, so only the output plays while it is open. An output that fails to open leaves the built-in synth playing.
- Release: how long a channel rests before Aether retunes it. Match the longest release of the synth's sound.
- MIDI delay: raise it if the MIDI synth sounds before the built-in one.
- The viewer's mute ends every MIDI note and sends none until unmuted; the volume scales velocity. Ending the session or quitting ends every note sent.

A software synth needs a virtual port: the IAC Driver in Audio MIDI Setup on macOS, a loopback port such as loopMIDI on Windows, or `snd-virmidi` on Linux (`sudo modprobe snd-virmidi`, then `aconnect` it to the synth). Settings lists the outputs each time it opens. Android, iOS and the web have no MIDI output.

To play to MIDI with no window, for example on a Raspberry Pi beside a node, see [Headless](headless.md).
