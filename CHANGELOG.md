# Changelog

All notable changes to Aether are documented here. The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [0.1.0] - 2026-11-30

The first release. Aether is a slow generative piece of music with a scene to match, shaped by the packets a Meshtastic node or MQTT broker hears. It only listens and sends nothing to the mesh.

Listen in a browser at [aether.meshtastic.org](https://aether.meshtastic.org), or try the latest build of `main` at [aether-snapshot.meshtastic.org](https://aether-snapshot.meshtastic.org). The [documentation](https://meshtastic.github.io/meshtastic-aether/) covers installing, connecting and the controls.

### Added

- Desktop (Linux, macOS and Windows), Android (phones, tablets, Android TV and Google TV), iOS and web apps from one
  Kotlin Multiplatform codebase, with the music synthesized in pure Kotlin on every target.
- Connect over Network (TCP, or a `ws://` or `wss://` WebSocket address), Bluetooth (in Chrome and Edge on the web),
  USB serial on desktop and Android, or a Meshtastic MQTT broker, the public one or your own, with default-key
  channels decrypted. Demo Mode plays a scripted mesh with a convention crowd and needs no node.
- The saved connection reconnects as soon as the app opens; Disconnect returns to the connect screen.
- Mesh-driven music and visuals in layers: each packet's facts shape its note and ripple, slow signals from the whole
  mesh move the tempo, mode, harmony and the cloud's motion, the faint lines follow who heard whom, and a clock
  skeleton picks the key by weekday and the mode by time of day. It sounds complete with no traffic at all.
- Suspended voicings that resolve across chord changes, slowly breathing pads that open up as packets arrive, a
  feedback shimmer, and new voices that fade in as nodes are first heard.
- Five genres: Ambient, plus Dub, Trance, Melodic House and Lo-Fi under Experimental. Dub drifts node loops in and
  out of phase under long echoes, Trance builds an arpeggio as nodes are heard, Melodic House loops a melody that
  packets add notes to, and Lo-Fi swings a downtempo beat under warm seventh chords. The Genre button in the HUD and
  the spatial view's bar (`G` on a keyboard, the D-pad on a TV remote) fades the music over to a new pick in about
  eight seconds and keeps it for next time; `--genre` picks one at launch.
- Two visuals: Ambient, a slowly turning cloud of glowing orbs, and Constellation, the mesh as still points of light
  on a night sky at each node's bearing, on a dome around you in a spatial view. The Visual button in the HUD (`V` on
  a keyboard) starts on Match genre and hands each node over to a new pick within a few seconds; `--visual` picks one
  at launch.
- Each node has its own motif and voice, a choir among them, and one node that floods the mesh can't take over the
  sound or the scene.
- No fixed node cap: each device grows the scene for as long as it keeps its full frame rate, up to 120 fps on a
  120 Hz display.
- A HUD with volume, mute, a brightness slider from true-black OLED night to projector, headphone mode, fullscreen,
  Settings and a two-press Disconnect, all reachable from a keyboard or a TV remote, and labeled for screen readers.
- Surround sound: Settings > Speakers or `--channels 5.1` and `--channels 7.1` place each node around the room by its
  bearing, on desktop, Android 13 and later, iPhone and iPad, and the browser. Stereo outputs are unchanged.
- Spatial view: the cloud around you in phone AR on Android, natively on an Android XR headset, and in a WebXR
  browser, with the music turning with your heading.
- On desktop, `--midi NAME` plays the notes to an external synth or DAW over MPE, with timing clock, and Settings
  has a MIDI output section. `--headless` plays with no window, to MIDI, the speakers, or a `--stream` on the local
  network.
- On Android the music and the connection keep playing in the background, with media controls.
- Deep links (`meshtastic://aether/connections?address=…` and the same path on aether.meshtastic.org) open the
  connect screen and ask before connecting.
- Android and desktop builds check this repository's releases for a newer build and install it from
  Settings > About, with a What's new list. Store installs, iOS and the web never update themselves.
- Settings > About links to the documentation, the source code, the license and the project's notices.
- Desktop installers with their own runtime: a `.deb` for Linux x64, a `.dmg` for Apple silicon macOS (ad hoc
  signed, not notarized: allow it under System Settings > Privacy & Security > Open Anyway) and an `.msi` for
  Windows x64. Executable jars stay for Linux and macOS.
- Launch flags on desktop for a connection, genre, visual, brightness, speakers, MIDI and the log level, and all but
  MIDI as intent extras on Android. [Run from source](https://meshtastic.github.io/meshtastic-aether/docs/install.html#run-from-source)
  lists them.

