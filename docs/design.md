# Aether design

An ambient music and visuals generator shaped by live Meshtastic mesh traffic, as a Compose Multiplatform app on the meshtastic-sdk.

## Intent

The app is inspired by iart's *Sonorous Reception* (190 S LaSalle, Chicago, 2022): a lobby sound sculpture where light and motion sensors locate visitors and 91 speakers play a generative score whose tempo follows the hour, scale follows the weekday, and texture follows the weather (15 instruments, 4 tempos, 7 keys and scales). Its sound designers, Idee und Klang, describe the principle: each local event lands on a fixed musical grid and hands off into an ambient bed, while crowd-level activity drives tension, density and intensity.

Here the mesh is the lobby. The app plays a slow autonomous piece that sounds good with no traffic at all, and the mesh perturbs it: packets are ornaments, nodes are voices, mesh activity is the crowd, and environment telemetry is the weather. It runs unattended for hours on a projector or as an installation without becoming a sonified dashboard.

## Goals

- One shared Kotlin codebase on all targets: JVM desktop, Android (including Android TV and Google TV), iOS and web (wasmJs). tvOS is not possible: Compose Multiplatform and meshtastic-sdk publish no tvOS variants.
- Built on the meshtastic-sdk `RadioClient`: `packets`, `fromRadio`, `nodes` and `telemetry.observe(node)`.
- Generative audio synthesized in shared Kotlin, with per-platform output only.
- A full-screen ambient visual driven by the same events and clock as the audio.
- Simulated, demo and replayed meshes on every target, for development, demos and listening tests without a node.
- Note events go through a seam: the synth and the MIDI output both take the composer's notes.

## Non-goals

- Sending anything to the mesh. The app is listen-only.
- Multi-speaker spatial installs beyond one device's output. Output is stereo, 5.1 or 7.1 from one device, and pan stands in for the nearest speakers.
- Stored history, accounts or settings sync. The app keeps only the saved connection and last transport, the volume and mute, the headphone mode, the brightness level, the speaker layout, the genre, the chosen visual, the pane opacity and the MIDI choices, on the device.
- App store publishing.
- A web kiosk mode.

## Anti-goals

- Dashboard sound: one instrument per packet type, a note for every packet regardless of context, pitches that ignore the harmony.
- Cacophony: a burst never smears. Per-packet notes are capped, expire, and give way to texture when the mesh is busy.
- A wall of drone: the bed breathes, thins and sometimes nearly stops. Silence is part of the piece.
- Dashboard look: no charts, node lists or chrome on the scene.
- Anything leaving the device: the only network traffic is the connection to the node or MQTT broker, a headless `--stream` or `--video` that serves the piece on the local network or `--video-to` that pushes it to the URL given, and, on Android and desktop builds from CI, the update check against this repository's GitHub releases.
- Burn-in: nothing static on screen for long.

## Constraints

- Toolchain: Kotlin and Compose Multiplatform at the versions in `common.module-template.yaml`, with Kotlin no older than the SDK's so its klibs link, and the SDK from Maven Central at the `meshtastic-sdk` version in `libs.versions.toml` (0.2.0 had no JS or Wasm klibs, no `transport-websocket` and no `fromRadio`). `core`, `testing`, `transport-websocket` and `transport-ble` publish `js` and `wasmJs` klibs. SDK modules may need `-Xskip-prerelease-check`, as the SDK's `samples/parity-app` does.
- Build: the JetBrains Kotlin Toolchain (alpha), not Gradle. The `./kotlin` and `kotlin.bat` wrappers pin the toolchain version (0.14.1). `project.yaml` lists the modules, `common.module-template.yaml` holds the Kotlin version, the Compose version and warnings as errors for every module, and versions live in a root `libs.versions.toml`.
  - Compose Multiplatform builds for jvm, android and wasmJs and links the SDK on each. The shared module and its tests also compile and run on the iOS simulator when built on a Mac.
  - A Linux `build` skips Apple targets silently, so iOS builds on a Mac only. Tests cannot read files on the iOS simulator, so fixtures are Kotlin constants.
  - Commands: `./kotlin build`, `./kotlin test -m <module> -p <platform>`, `./kotlin check`, `./kotlin run -m <module>`.
- Browser links: the SDK's WebSocket transport needs a node that serves the phone API over WebSocket (firmware PRs #12412-12414). Bluetooth goes through Web Bluetooth, which only Chrome and Edge have, only on a secure page, and which offers a device chooser opened from a gesture instead of a scan.
- Browser audio needs a user gesture.
- Dependencies: only the SDK, MQTTastic (the MQTT client), kotlinx-coroutines and JetBrains Compose (with Navigation 3 and Material 3 adaptive), plus `androidx.activity`, Jetpack XR and ARCore in the Android entry point. Anything else is written in the repository on platform APIs; `AGENTS.md` holds the exact list.
- The SDK's Wasm engine is tested on Node.js only, never in a browser.
- License GPL-3.0-or-later. Ported code is GPL-3.0-or-later compatible (MIT, BSD, Apache-2.0 or public domain), and its notices live in `NOTICE`. Shadertoy code (non-commercial license) and Faust's `vital_rev` and `kb_rom_rev1` (GPL-3.0-only) are excluded.

## Decisions

1. Synth in shared Kotlin, with a thin per-platform PCM sink. It is self-contained on every target and testable offline; the sound is limited to what the repository writes.
2. MIDI out is an addition to the built-in synth, never a replacement: a synth app or DAW can sound better, but it needs setup per install and works only on desktop. On desktop the composer's notes can also go to a MIDI output, each as the nearest key plus a pitch bend on its own MPE channel, with the built-in synth muted by default while it plays.
3. Synth in shared Kotlin with a note-event seam, which the MIDI output also takes.
4. Every audio sink is an `expect`/`actual` on platform APIs with no third-party audio library. kc-audio-bridge (Apache-2.0) is reference reading only.
5. The Kotlin Toolchain is the build tool, with Gradle as the fallback.
6. The piece is autonomous with long-form harmonic movement, perturbed by the mesh. A note per packet over a static drone is one drone for hours at a few packets a minute.

## How it works

```
MeshSource ──MeshEvent──▶ MusicComposer ──NoteEvent/ControlEvent (sample time)──▶ MusicSynth ──PCM──▶ AudioSink
     │                          │                                                                    │
     └──────MeshEvent───────────┴──SceneModel──▶ SceneVisual ──DisplayList──▶ host ◀── playback position ┘
```

### Clock

One clock: the audio sample counter (a `Long`). The composer schedules every event at a sample frame inside a lookahead window (400 ms on desktop, Android and iOS; 1.2 s on web), filled by a timer, as in Chris Wilson's "A tale of two clocks". The synth renders ahead of playback, so GC pauses on Kotlin/Native and Wasm don't reach the speaker. The visual fires a packet's ripple when the sink's playback position reaches that note's frame, so sight and sound agree. Phases and times use `Double` or sample counts, never `Float`, so nothing drifts over days.

### MeshSource

`MeshSource` emits app-level `MeshEvent`s, so the composer never sees protobufs:

- `PacketHeard(from, kind, snr, rssi, hopsTaken?, viaMqtt, ...)` where `hopsTaken` is null when `hop_start == 0` (older firmware), meaning unknown, not direct. It also carries the destination, the relay byte, whether it was addressed to the connected node, the payload size and the channel. A text's payload is never decoded.
- `NodeSeen(node, name, position?, firstThisSession, role, hardware)` and `NodeGone(node)`.
- `Environment(node, temperature?, humidity?, pressure?, wind?, lux?, wind direction, gust, lull)`.
- `Health(node, battery, voltage, uptime)` from each node's device metrics, and `Vitals(channelUtilization?, airUtilTx?)` and `Stats` (LocalStats) from the connected node.
- `Self`, `Neighbors` and `Route` for the connected node, neighbor reports and traceroutes.
- `Link(connecting | warmingUp | connected | simulated | replaying | lost)`.

What a client hears: firmware forwards to the phone only packets that are broadcast or addressed to the connected node (`RoutingModule.cpp`), and the SDK's `packets` drops any packet without a decoded payload (`RadioClient.kt` KDoc). Unicasts between other nodes (most acks, routing, traceroutes) never arrive.

Implementations:

- `SdkMeshSource(RadioClient)`:
  - Decoded packets come from `packets`. Encrypted broadcasts come from a second mapper on `fromRadio` that takes only `FromRadio.packet` frames with no `decoded` payload, so the two never overlap. `fromRadio` is lossy past 256 buffered envelopes, which is fine for music.
  - Nodes come from `nodes`, and environment telemetry from `telemetry.observe(node)` per node as nodes appear.
  - Warm-up: `nodes` re-sends a full `Snapshot` after every reconnect and retained handshake packets flush at `Ready`, so for a short window after each `Connected` the source updates state silently and emits no `PacketHeard`.
  - Storage is `InMemoryStorageProvider`, and auto-reconnect is on.
- `ReplayMeshSource(capture)` replays a capture of timestamped `FromRadio` frames at 1x or faster; the app ships a bundled synthetic capture. Real captures hold real names and positions, so they stay local and are never committed, and committed fixtures are synthetic or scrubbed.
- `SimulatedMeshSource(seed)` runs up to 200 fake nodes (the offline renders use 6 for sparse and 150 for busy), each broadcasting on its own period per portnum, roughly like firmware defaults (position, telemetry and nodeinfo on intervals of minutes to hours, with jitter), plus occasional text, a share of encrypted broadcasts and rare routing. Each node is heard at its own steady RSSI, SNR and route, with a little variation per packet, and environment sensors sit on about 4 percent of nodes, as in real captures. Traffic is periodic, not Poisson: real traffic is a set of slow loops of unrelated periods, which is Eno's tape-loop method for free, and the music is tuned against that.
- `DemoMeshSource` is a scripted five-minute mesh for the connect screen: nodes arrive one by one, traffic rises and falls, a router, a tracker and a sensor speak, and a pressure fall reverses the rotation. Behind the story a convention crowd of a few hundred nodes, an hour of the meshtastic-mcp `defcon` sim squeezed into the loop and moved onto the demo's origin (`scripts/demo-crowd.py` regenerates it), joins the node DB unwelcomed and carries most of the traffic, with no weather of its own. The mesh-driven parameters document describes the sweep.

- `MqttMeshSource` subscribes to a Meshtastic MQTT broker's protobuf packets and map reports through MQTTastic, decrypts default-key channels and one private channel's key, plays a packet several gateways relay once, and lets in as many nodes as the device can draw without slowing down (`NodeAllowance`, judged against the device's own pace, never fewer than 200), turning over nodes heard only once after 20 s of silence and others after two minutes.

Transports per target, picked on the connect screen:

| Target | Transports |
| --- | --- |
| Desktop | Network (TCP or WebSocket), Bluetooth, USB serial, MQTT |
| Android | Network (TCP or WebSocket), Bluetooth, USB serial, MQTT |
| iOS | Network (TCP or WebSocket), Bluetooth, MQTT |
| Web | Network (WebSocket only), Bluetooth (Chrome and Edge), MQTT (WebSocket brokers only) |
| All | Demo Mode; replay by `--replay` (the `replay` extra on Android) |

Desktop, Android (including TV) and iOS are the unattended install targets: the last Network, USB or MQTT connection is remembered and reconnects on launch, and audio starts with it. Demo Mode starts only from its Start button or `--demo`. Web is a demo and development target: it opens on a "tap to start" screen.

### Composer

Each genre pairs a `MusicComposer` with a `MusicSynth` under `MusicGenre`, in its own module. This section and the next describe Ambient, the default genre; Dub, Trance, Melodic House and Lo-Fi are step-sequenced on the shared `StepGrid` and play through the shared tempo-synced `StepSynth`, each with its own tuning; Fireplace plays no music, only the sound of a fire, on its own `FireSynth`.

The composer is pure and deterministic given (events, clock, seed). This is where the character lives.

The autonomous piece sounds complete with zero packets:

- Harmonic field: a slow progression in the day's key, one chord every 2-8 minutes, voice-led (common tones held, others move by step). In seven-note modes about a third of changes try a sus2 or sus4 voicing, kept only when it still leads by step, holds a common tone and has no comma-off interval. On half the changes one moving inner voice holds its old pitch for 5 s as a suspension before it resolves. Chords are built from the current mode. A session opens on the tonic chord, and a pull toward it grows with each change away, so the key is confirmed every few chords rather than only implied.
- Long form: sections of 20-60 minutes on a roughly 110-minute energy arc. Layers enter and leave: sub drone, pad, slow loop voices, a high shimmer. Some passages thin to near silence. Each bed layer also breathes on its own prime period of 7 to 12 minutes, by 10% (drone) to 45% (shimmer).
- Loop voices: each chord tone repeats on its own prime period of 17-59 s, scaled by the phrase speed (about 11-120 s), with periods unrelated to each other (Music for Airports, Generative.fm's Eno Machine), so the texture never exactly repeats.
- Just intonation: every pitch starts on a 5-limit frame on the key, and each chord moves its voices a syntonic comma (81/80) either way where that makes its intervals purest (least summed Tenney harmonic distance, with a cost on comma-off pairs such as 40/27). ii, v and bVII get pure fifths and thirds instead of the fixed frame's wolves, and the key's tonic and fifth never move, so the hour chime stays in tune. Ornaments, loops and the drone take the same tuning through `Chord.ratio`.

Time and weather change the rules, following *Sonorous Reception* and Eno's Reflection:

- Weekday picks the key (7 roots).
- Time of day picks mode brightness, density, register, decay length and loop periods: Lydian or Ionian in the morning, Mixolydian or Dorian through the afternoon, Aeolian at night and Phrygian in the darkest hours, back toward home by evening; sparser, lower and longer-decaying late at night. No Locrian.
- Weather sets texture, scaled to the mesh's own rolling range (per-quantity min and max over about a week, absolute defaults until there is data), so a cold season isn't one dull setting for months: temperature sets brightness (filter, FM index), humidity sets reverb size and wetness, falling pressure sets slow detuned movement, and wind or lux sets noise and shimmer. A quantity no node reports adds nothing: most meshes have no wind, lux or pressure sensor, so detune sits at its neutral and the hiss and shimmer come only from tension and the form. The hiss belongs to the bed and thins with it, so a rest is quiet.

The mesh perturbs the piece:

- Crowd sets tension. `MeshMood` smooths the packet rate, active node count, mean SNR and channel utilization against their own rolling range, and they set density, brightness and tension of the autonomous piece. A busy mesh thickens the bed, and packet reverb tails feed the pad.
- Packets are ornaments. A node's role picks the instrument family and its hardware model picks the voice within it; the packet kind is articulation (attack, length, brightness), not the instrument. [`mesh-driven-parameters.md`](mesh-driven-parameters.md) has the per-event mappings.
  - Pitch: the node number hashes to a chord-tone role (root, third, fifth, seventh, ninth) and a fixed register band, so a node keeps its place in the harmony as chords move and its notes form phrases, not leaps.
  - Timing: soft quantization to a slow grid, keeping each node's broadcast rhythm.
  - Velocity comes from SNR (range-limited), and pan from the sender's bearing relative to the connected node (center, slightly wide, if unknown).
  - Distance comes from hops taken: direct is dry and close, each hop adds reverb send and lowpass, an echo repeats for every three hops (rounded to nearest, at most two), unknown is the mesh's recent mean hop count (the middle distance before there is one), and via MQTT is one step further.
  - Encrypted broadcasts are a pitchless filtered breath, so other channels read as weather, not melody.
  - Variation: small timing jitter, hop echoes, and a motif that develops. Each play may redraw one of its steps (after Marbles' deja vu), drawing from a 1/f contour (Voss-McCartney pink noise mapped to an even spread), the opening note stays the node's role, and the original returns every eighth play. A node keeps its role and band, so there is no octave shift or per-pitch repeat limit. Its phrase follows one of three dynamic shapes its node number picks: each note softer, an arch, or a swell to the last note.
  - A text climbs through its sender's motif, an octave per pass, so each sender's phrases have their own shape. The phrase is four notes in a still mesh and loses one for each third of the way the packet rate climbs to the thinning threshold, where a text is one note like any packet. Nothing in a text sets it: the payload is never decoded.
- Density control: a fixed number of ornament slots (as in Listen to Wikipedia's 15 slots), each held for a short time. A note that can't get a slot within a short TTL is dropped, never queued indefinitely. Above an activity threshold, per-packet notes thin to a sample and the crowd parameters carry the rest.
- Human events bend the piece. A text that ends five minutes without texts triggers, after a minimum gap, a chord change; where texts are constant the chord keeps its own pace. A node seen for the first time this session gets a soft swell, and the three newest hum their chord role over the pad, fading out over 12 minutes.
- Quiet mesh: recently heard nodes return as soft memory notes on loop periods, and the autonomous piece carries the rest.

Output is `NoteEvent(voice, pitch, velocity, pan, sends, atFrame)` and `ControlEvent`s (chord, mode, texture, layer levels). `NoteSink` is the seam, and the synth is its one implementation.

### Synth

The synth is pure Kotlin and renders stereo `FloatArray` blocks at the sink's sample rate (not assumed 48 kHz), with no allocation in the render loop and a tiny noise floor injected into feedback paths against denormal CPU spikes. It has about 24 voices with stealing and a soft limiter on the master. A bed note (Pad, Drone or Shimmer, not a node's) at the pitch and pan of a sounding one carries that voice on from its current level instead of starting another, so the bed's 20 s tick never dips; pads stagger their entries only when the chord changes.

Building blocks, ported (licenses checked against the repositories):

- Main reverb: the Clouds reverb (Dattorro and Griesinger topology with modulated delays, about 70 lines, MIT, `pichenettes/eurorack` `clouds/dsp/fx/reverb.h`), tuned for 10-30 s tails. It is not Freeverb, which is metallic on sparse plucks.
- Chorus: Plaits `ensemble` (MIT). Shimmer: Clouds `pitch_shifter` (MIT).
- Bells and bowls: a modal resonator after Rings and Plaits (MIT) and FM pairs. Plucks: Karplus-Strong (Plaits string, MIT). Pads: polyBLEP oscillators through stmlib's state-variable filter (MIT).

Sustained voices (pad, drone, bowed, choir) breathe: each voice slot sweeps its filter cutoff by up to 34% on its own prime period of 13 to 37 s, and the choir glides between /u/, /o/, /a/ and /e/ formants on the same cycle. The bowed voice starts its vibrato 0.35 s into a note. The noise texture blends its low-passed hiss with two band-passed bands on the key root's third and fourth harmonics, a little of the pitch-shifted shimmer feeds back into the reverb, and the pads dip by up to about 2 dB under loud ornaments so packet notes stay clear.

Headphone placement (`BinauralPanner`): a spherical-head model, not measured HRIRs. Each dry voice is placed at the side its note's pan gives. The far ear hears it up to 0.66 ms later (Woodworth's delay with a 0.0875 m head) and with its highs shaded by Brown and Duda's head-shadow shelf; a voice straight ahead is identical to the constant-power pan. Pads keep their pan and chorus (their 4 ms delays would comb with a delay), the reverb stays stereo and the limiter stays last. A switch crossfades over 0.3 s, so it never clicks. It is off by default. On a Chromecast release build the audio thread measured 45.6 percent of a core with it on and 50.6 percent without, within run-to-run noise.

The `tools` module renders the synth offline to WAV for listening tests, from any start time (`--at`), and analyzes a WAV per five-minute window: peak, RMS, clipping, spectral centroid, onsets, BS.1770 integrated loudness, the share of energy at or below 120 Hz, a score for a level envelope that repeats every 20 s, and the longest rest 40 dB under the window's median. `video` renders a demo offline: the app's `AmbientEngine` on a virtual clock over the simulated mesh, its audio pulled through `OfflineSink` (an `AudioSink` whose playback clock is the frames pulled) and `AmbientScene` drawn with `ImageComposeScene` at exactly the frame rate, encoded by ffmpeg, so a demo needs no display, GPU or speakers and every picture sits on its audio frame.

### AudioSink

`AudioSink` interface: `sampleRate`, `start(renderer: BlockRenderer)`, `stop()`, `playbackFrame()`.

- Desktop: `javax.sound.sampled.SourceDataLine` on a dedicated thread.
- Android: `AudioTrack` (float PCM, streaming) on a dedicated thread.
- iOS: `AVAudioEngine` and `AVAudioPlayerNode.scheduleBuffer`, fed from a thread the app owns, never an `AVAudioSourceNode` render block, so Kotlin/Native GC never runs on the realtime thread.
- Web: Web Audio `AudioBufferSourceNode` chunks scheduled about 1 s ahead of `currentTime` from the main thread. There is no AudioWorklet or SharedArrayBuffer, so no COOP or COEP headers are needed.

### Visual

The scene is full screen, dark and on the shared clock. `SceneModel` (in `visual-api`) holds the facts: the anchor (the connected node, at the center), an orb per node, edges, ripples and pulses. A `SceneVisual` turns them into a `DisplayList` of sprites, lines and rings each frame, and every host draws that list: the flat Compose scene, the Android XR and phone AR views, WebXR and the offline video render. Every visual draws nodes, anchors, pulses and ripples in each node's Meshtastic color through `SceneColors` in `visual-api`. A switch of visual hands each node over at its own moment within four seconds while the backdrop blends. The bullets below describe Ambient, the default visual; Constellation, the second, draws fixed stars on a night sky at each node's true bearing, Contour, the third, draws contour lines from the altitudes nodes report, Strands, the fourth, hangs a swaying strand for each node around the compass, Fireplace, the fifth, which Match genre draws for the Fireplace genre, burns a fire close up over a mound of coals, one coal for each node, tinting the flames over a node's coal when it is heard, and [`visuals.md`](visuals.md) is the guide to writing another.

- Background: a slow gradient whose hue follows time of day and whose sway follows the texture (an integrated phase, so a change bends it and never jumps it), dithered by at most two code values so projectors don't band. Brightness at 30 and below draws no dither, so its black stays off.
- Nodes: soft glowing orbs placed by position relative to the connected node, with robust auto-fit (percentile bounds; far outliers such as MQTT nodes pinned to the edge), or at a position seeded from the node number when there is no position. Glow follows activity, and orbs fade when a node goes quiet. A relayout glides each orb to its new place, and the gravity layer moves each orb a little around it (`OrbitalField`).
- Edges: a faint line between two nodes that heard each other (from packets the connected node heard off the air, neighbor reports and traceroutes), weighted by SNR and fading unless heard again.
- Packets: a ripple from the sender's orb when its note sounds, colored by articulation and sized by SNR; hop echoes as fainter rings; a pulse from the sender to the anchor for each packet (through the relay when its byte names a known node) and along each leg of a traceroute; encrypted traffic as a faint haze that follows the encrypted share of recent packets.
- Renderer: the flat host draws the display list on a plain Compose Canvas on every target. Skia runtime shaders (Skiko `RuntimeEffect` on desktop, iOS and web; `RuntimeShader` on Android 33 and later) are an optional enhancement for the background.
- Burn-in: the field drifts slowly and dims at night. OLED screens are the real risk; most projectors are not.
- A hidden HUD (tap, click or `H`) shows a status card with link state, node count, key, and the genre and visual with their icons, and a floating toolbar with volume and brightness popouts, the genre picker, the visual picker, headphones, fullscreen, Settings (which holds the Debug Panel while a session plays) and a two-press disconnect. It follows Material 3 Expressive with the standard motion scheme, so nothing overshoots, and when the system asks for reduced motion the HUD only fades, ripples fade in place and the cloud turns at half speed ([Controls](controls.md)). `--kiosk` drops Settings and Disconnect for a public install. Fullscreen is available on desktop, on web and on Android phones and tablets (system bars), and is hidden on a TV; keep-awake runs on every target. Where the browser has WebXR the web build's toolbar adds Spatial view: the cloud around a viewer who stands on the anchor ring, in AR where the device has passthrough and VR otherwise, with orbs, edges, pulses, the ring, ripples as rings that face the viewer with the flat scene's stroke widths and dashes, and the haze as a band of glow behind the cloud. A phone's web AR session shows the same hint and camera brightness slider over the cloud as the Android AR view. On an Android XR headset the Android build adds the same view natively, in a dark Full Space with the app panel in front of the viewer and the shared spatial bar on a panel below their gaze, its brightness slider on the passthrough's opacity, and on a phone or tablet with a camera it opens it in AR over the dimmed camera image through ARCore.

## Project shape

A standalone repository with these modules:

- `engine`: a KMP library without Compose for all targets: sources, mood, the music contracts and shared theory, the synth primitives, the audio and MIDI sinks and the log.
- `genre-ambient`, `genre-dub`, `genre-trance`, `genre-house`, `genre-lofi`, `genre-holiday`, `genre-fireplace`: one composer and synth pair each, on `engine`. Every build lists all seven, Fireplace under Experimental.
- `visual-api`: the contract a visual draws through, on `engine`, with no Compose. `visual-ambient` is the default visual; `visual-constellation` is the second visual, fixed stars on a night sky; `visual-contour` is the third, contour lines of the mesh's terrain; `visual-strands` is the fourth, a swaying strand for each node hung around the compass; `visual-holiday` is the fifth, a snowy spruce whose ornaments are the nodes; `visual-fireplace` is the sixth, a close-up fire over a bed of coals that Match genre draws for Fireplace; `visual-template` is the starting point that `scripts/new-visual.sh` copies, never registered.
- `shared`: a KMP library with Compose for all targets that exports `engine`, the genres and the visuals and registers them: the scene hosts, UI, the app shell, the link pickers and updates.
- `desktopApp`, `androidApp`, `iosApp`, `webApp`: thin entry points.
- `tools`: offline render and analyze commands.
- `blescan`: a Bluetooth scan check.

## Testing

- Listening gate: one-hour WAV renders at three densities (silent, sparse, busy), judged by ear after composer changes.
- Composer in common tests, with expected values from music theory and this document: ornament pitches are chord tones of the current chord in the node's band; a node keeps its role across chord changes; chord changes voice-lead (held common tones); no Locrian; slots and TTL hold under a burst of 200 packets; warm-up emits no notes for a snapshot flush; `hop_start == 0` maps to unknown distance; weather scales to the rolling range; a text after a lull triggers a chord change, and constant texts do not.
- Synth: the reverb port's tail length, decay, denormal floor and tank tap are checked; no NaN; nothing past the limiter; silence after release; no allocation in the render loop on JVM.
- Mesh mapping: hand-built `MeshPacket`s and `FromRadio` frames (from the proto) go through both mappers, including an encrypted frame reaching `PacketHeard` as `Encrypted` and a decoded `FromRadio.packet` being ignored by the raw mapper.
- Each target makes sound and shows the scene once; iOS runs on a Mac.
- Loudness: `LoudnessTargetTest` renders every registered genre offline and holds it to -16 LUFS on a busy mesh and a true peak at or below -1 dBTP ([`tools.md`](tools.md#loudness)).
- Coverage: CI fails under 85 percent JVM line coverage of `engine`, the genre and visual modules, `shared` and `tools` (`scripts/coverage.sh`).

## Prior art used

- iart and Idee und Klang, *Sonorous Reception*: hour, weekday and weather mapping; events on a grid handing off to a bed; crowd sets tension.
- Brian Eno, Music for Airports and Reflection: unrelated loop periods; the day changing the rules.
- Generative.fm (MIT, `generativefm/generators`): note-stream variation operators; per-tone loop periods.
- Listen to Wikipedia (BSD-3, `hatnote/listen-to-wikipedia`): ornament slots; a swell for newcomers; positions seeded from identity.
- Mutable Instruments (MIT, `pichenettes/eurorack`, `stmlib`) and Faust `reverbs.lib` (MIT parts): reverb, chorus, shimmer, modal, string and filters.
- kc-audio-bridge (Apache-2.0): reference reading for the platform sinks.
- Peep, the network auralizer: continuous background following network state.
- Mutable Instruments Marbles (MIT, idea only): deja vu for developing motifs.
- Tenney's harmonic distance and adaptive just intonation (Stange, Wick and Hinrichsen 2018): per-chord tuning.
- ITU-R BS.1770 and EBU Tech 3341: the analyzer's loudness and its test signals.
- The full survey with sources is in [`prior-art.md`](prior-art.md).

## Tuned in code

Exact presets and timbres, the chord vocabulary and progression rules, the weekday key table, section lengths, slot count and TTL, warm-up length, reverb tuning, colors, layout math, simulator periods and the connect screen layout are set in the source and tuned by ear.

## Status

Built:

- Mesh, composer, synth and audio sink, with the visual and UI reading the engine, on jvm, android, iOS (source and simulator build) and wasmJs.
- SDK, simulated, replay and demo sources; a connect screen with TCP, Bluetooth, USB serial, WebSocket, MQTT and a saved link with auto-connect.
- Clouds-topology reverb, polyBLEP, FM, modal, Karplus-Strong and pitch-shifter voices in pure Kotlin.
- An update check on Android and desktop that follows the build's own channel (a snapshot is its own app), desktop installers (deb, AppImage, dmg, msi), a signed apt repository beside the deb on each release and snapshot, and a web build deployed from every release and snapshot.
- A file log on desktop, a HUD with key controls, and the `tools` render, analyze, video and MIDI export commands.
- MIDI output on desktop: `--midi` and a Settings section, timed to the audio sink, ending every note on stop or exit. Settings is a list-detail of topics on a Navigation 3 back stack, laid out by the window, over the running scene, which is drawn once beneath the whole stack; the panes' background takes the Appearance opacity and their text stays opaque.
- Genres and visuals as modules: Ambient, Dub, Trance, Melodic House, Lo-Fi, Holiday and the experimental Fireplace in every build, and Ambient, Constellation, Contour, Strands, Holiday and Fireplace as listed visuals in every build, picked from a list that starts on Match genre, with each node handed over within about four seconds.
- Surround output (stereo, 5.1 or 7.1 under Settings > Speakers) on every client, and Spatial view in WebXR browsers, on Android XR headsets and in phone AR.
- Headless play on desktop with no window (`--headless`), to MIDI, the speakers, a WAV stream or H.264 video (`--video`), and `meshtastic://aether` deep links.
- Kiosk mode (`--kiosk`) on desktop and Android, which hides Settings and Disconnect, and an audio output watchdog that exits with status 3 when the output stalls, in a desktop kiosk or headless run.
- Background playback on Android with the system media controls and a TV's Now Playing, which name the genre, visual, source and nodes heard, skip to the next genre and change the visual.
- Reduced motion from the system setting (Windows has none the app can read), and Debug Panel pins with `--tune` to hold a parameter for a session or a render.
- Mesh-driven parameters, pass 1: the per-event layer and palettes, `MeshMood` with `ParamValues`, rotation (speed, tilt and wobble, direction), gravity and orbits, the coverage log, the Debug Panel and the demo sweep. A 6 hour run on a Mac against a real mesh held 59.9 fps and 340 MB with no warnings; no person has judged the sound or the visuals from it.

Not built:

- Mesh-driven parameters, pass 2: the landscape mappings beyond those built (reverb, brightness, detune, ensemble, echo, ornament TTL, pad level, haze, background hue and the rest of the Layer 2 table), which wait on coverage data.
- A desktop capture mode; replay plays a bundled synthetic capture.
- WebSerial.
- MIDI output on Android, iOS and the web, MIDI texture controllers, MIDI hot-plug while Settings is open, and an OSC output.
- A run of iOS on a device, and of web in a browser against a node.

Planned for 0.3.0, each still open to change:

- A projector window and a Studio window on desktop, behind one `PaneHost` interface that Android, iPad and an XR settings panel can follow. The desktop session moves out of window composition first: `desktopApp/src/main.kt` builds `HostWindow` without `sessions`, so `App.kt` keeps the session in the window (`rememberWindowSessions`).
- A Linux arm64 build, an arm64 suite in the apt repository, and a headless and `--video` run on a Raspberry Pi. CI builds linux-x64, macos-arm64 and windows-x64 today.
- A Loops pane on the desktop Studio window only: rows by voice in the node's scene color, no node names or IDs, read-only with mute and solo.
- A shared voice core the genres draw from. `SynthVoice` (Ambient) and `StepVoice` implement their voices separately, so this rewrites both synths. Macros, patch files and imports follow it, not with it.
- A sixth genre, after the five have been heard.
- Backdrop blur behind panes only if the tint isn't enough on a TV, built here rather than taken as a dependency.
- Publishing the signed AAB the release already builds to Google Play.
- Finding why the Chromecast held about 45 fps on 1 December 2026 where earlier builds held 56 to 59.
