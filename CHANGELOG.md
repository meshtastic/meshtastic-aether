# Changelog

All notable changes to Aether are documented here. The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [0.2.1] - 2026-12-02

### Changed

- Constellation, Contour, and Strands draw each node, your own node's ring, pulses, and heard rings in the node's own Meshtastic color, matching Ambient.
- Constellation, Contour, and Strands now glide smoothly as nodes join or leave, follow the music's color, breathing, and tempo parameters, and respond directly to incoming packets.

### Fixed

- Black out the backdrop cleanly on Constellation, Contour, and Strands, desaturate every visual when disconnected, slow Constellation's twinkle under reduced motion, clear stale gradient sway when switching away from Ambient, and speed up Ambient depth sorting and disc distance layout.
- Keep the node budget steady when switching visuals on busy MQTT brokers, speed up Constellation halos, Contour terrain updates, Strands frames, and node color lookup on TV hardware, and fix popout focus and MQTT subscribe cleanup.

## [0.2.0] - 2026-12-01

Two new visuals, every genre out of Experimental, and steadier public installs. Aether now plays five genres, Ambient,
Dub, Trance, Melodic House and Lo-Fi, and draws four visuals, Ambient, Constellation, Contour and Strands.

Listen in a browser at [aether.meshtastic.org](https://aether.meshtastic.org), or read the
[documentation](https://meshtastic.github.io/meshtastic-aether/) for installing, connecting and the controls.

### Added

- Contour, a new visual: slow contour lines of the mesh's terrain drawn from the altitudes nodes report, each node a
  small ring and a thin ring going out when it is heard; in a spatial view the lines stand at their own heights, a
  terraced island around you. Pick it from the Visual button or start on it with `--visual contour`.
- Strands, a new visual: a swaying strand hung around the compass for each node, longer the nearer the node, ending in
  a bead of light that brightens and sends out a thin ring when the node is heard. In the spatial view the strands
  hang around you at their bearings. Pick it from the Visual button or start on it with `--visual strands`.
- Settings opens over the live scene instead of hiding it, and Settings > Appearance sets how much of it shows through
  the panes (60 to 100 percent, saved). Settings closes after two minutes untouched.
- Android's media controls, a TV's Now Playing and the phone's TV remote show the genre playing, the visual, the
  source and the nodes heard, with the æther mark, as a live piece with no scrubber. Skip next moves to the next genre
  and Next visual changes the visual.
- Aether follows the system's reduced motion setting: the HUD only fades, ripples fade in place, and the cloud turns
  at half speed, in the spatial view too.
- `--kiosk` (the `kiosk` extra on Android and Android TV) locks a public install: the HUD has no Settings or
  Disconnect, the D key does nothing, and Back only closes the HUD.
- A headless run, or a desktop kiosk, exits with status 3 when its audio output takes nothing for 10 s, so systemd or
  a launcher restarts it.
- The Linux deb updates through apt: each release and the snapshot are a signed apt repository to add once.
- Headless mode can stream the scene as video: `--video [WxH[@FPS]]` sends it with the music as H.264 and AAC at
  `/video` on the `--stream` port, or pushes it to an RTSP, RTMP or SRT server with `--video-to URL`. It needs ffmpeg.
  `--video-encoder nvenc` encodes it on an NVIDIA GPU in place of x264.
- The Debug Panel can pin each parameter at its value for the session and move it within the range the mesh drives
  it through, and `--tune key=value` sets the same pins at launch, in headless mode and in offline renders.

### Changed

- Dub, Trance, Melodic House and Lo-Fi graduate from Experimental: the genre list shows all five genres together.
- Demo Mode no longer starts by itself at launch: the app opens on the connect screen with Demo chosen, and Start
  plays it. `--demo` still starts it at launch.

### Fixed

- Dub, Trance, Melodic House and Lo-Fi keep a node's loop, arp step, melody note or chop playing for longer on a
  quiet mesh, about three of its gaps between packets and up to four minutes, so a sparse mesh is heard in them
  instead of every part fading before the next node speaks.
- MQTT stays connected to brokers that send topic aliases unasked, instead of dropping with Topic Alias Invalid.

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

