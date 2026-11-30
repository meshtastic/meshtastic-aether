# Changelog

All notable changes to Aether are documented here. The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [0.1.0] - 2026-11-30

### Added

- A slow generative piece of music and visuals that plays on its own and is shaped by live Meshtastic traffic: packets are ornaments, nodes are voices, and mesh activity is the crowd. The app only listens and sends nothing to the mesh.
- Desktop (JVM, on JetBrains Runtime), Android (phones, tablets, Android TV and Google TV), iOS and web (Wasm) targets on a shared Kotlin Multiplatform codebase, built with the Kotlin Toolchain.
- Links to a node over TCP and Bluetooth (neither on web), USB serial (desktop and Android) and WebSocket (the firmware's `/api/v1/ws`, prefilled with `wss://` on web and `ws://` in the native apps), plus a scripted demo mesh and a replay of a bundled capture. Desktop, Android and iOS remember the last demo, TCP, USB or WebSocket link and reconnect after a cancelable countdown.
- Mesh-driven parameters in four layers: per-packet facts (node role and hardware, hops, SNR, RSSI, MQTT, position, battery, payload size) shape each note and ripple; slow self-normalized signals from the whole mesh move the rotation, phrase speed, mode lean, the pull toward pentatonic and gravity; the cloud rotates with a mesh-driven speed, tilt and direction; and a gravity layer circles each orb around its place with Kepler-style timing, leans linked nodes together and kicks a node on each packet.
- The wobble follows the median channel use that nearly every node reports when no node reports wind, which real meshes almost never do.
- A clock skeleton under the mesh: weekday picks the key, time of day picks the mode and register, with an hour chime, dawn and dusk, a night dim and a long form.
- About 15 instruments, 8 scales and 4 tempo bands, synthesized in pure Kotlin with a Clouds-topology reverb.
- A headphone mode that places each dry voice to the side of the head with an interaural delay and head shadow, crossfaded over 0.3 s. Off by default; pads, reverb and limiter are unchanged.
- A Material 3 Expressive connect screen: a connected group of link types (Network, Bluetooth, USB, WebSocket, Demo) that opens on Network or the type last chosen, with focus on it for a remote or keyboard, one pane at a time, inline field errors, a Bluetooth scan with a loading indicator, a countdown banner with a wavy progress bar, Connect now and Cancel, and layouts for compact, medium and expanded widths.
- A floating-toolbar HUD with mute, volume, a Look menu (Standard, Projector, OLED night), headphones, Drivers, fullscreen and a two-press Disconnect, plus a status card, tooltips with a keyboard and haptic ticks. The Drivers panel lists each parameter with its live value and the signal driving it.
- Keys: H HUD, F fullscreen, M mute, P headphones, Up and Down volume, D disconnect, Esc close; on a TV remote Select opens the HUD, Play/Pause mutes, Back closes the HUD and then the session, and the volume slider lets Left and Right move along the toolbar. A macOS menu bar mirrors the keys.
- Android TV and Google TV: a leanback launcher entry with a banner, a focused Connect button and a larger safe margin on the connect screen.
- Launch flags `--demo`, `--replay`, `--tcp host[:port]`, `--serial PORT`, `--ask`, `--fullscreen` and `--look standard|projector|oled` on desktop, and the same as intent extras on Android (`--es tcp host:port`, `--es serial <port>`, `--ez demo true`, `--ez replay true`, `--es look oled`, `--ez ask true`).
- Fullscreen on desktop, on web and on Android phones and tablets, and keep-awake everywhere.
- A status line that shows for 10 seconds after its text changes and for 10 seconds each minute, stepping down one of four heights so it never sits on the same pixels.
- A local log with a session summary every minute and a coverage line that counts which telemetry fields the mesh reports, including channel use.
- Desktop: `AETHER_RECORD_AUDIO=out.wav` records what the app plays for demo videos, across reconnects; an `out.wav.start` file holds the wall-clock start in epoch milliseconds.
- The `tools` module renders the simulated mesh to a WAV file and analyzes it, and the `blescan` module scans for nodes over Bluetooth.
- App icons for Android, iOS, desktop and web with branded launch backgrounds, an Android TV banner, and the in-app glyph and tagline, each with the Meshtastic M mark on the orb.
- On Android the music and the link carry on behind another app, with the screen off and after the app is swiped away,
  with play, pause and stop in the system media controls; pause keeps the link open, and a call or another app's audio
  pauses Aether.
- In the Spatial view on a phone, and in a web AR or headset session, the music turns with the viewer: each new note from a node with a position sounds from that node's direction in the room.
- Deep links open the connect screen and ask to connect: `meshtastic://aether/connections?address=…`, or the same
  path on aether.meshtastic.org, with meshtastic-android's address prefixes (`t` for TCP, `s` for USB serial, `n` to
  disconnect) and `ws://` or `wss://` WebSocket addresses. They work on Android, on the web and on the desktop command
  line.
- Demo Mode plays a convention crowd behind its story: a few hundred nodes from a simulated DEF CON mesh,
  heavy with encrypted and MQTT-relayed traffic, swelling and settling with the loop.
- The desktop app now ships as installers with their own runtime: a `.deb` for Linux x64, a `.dmg` for Apple silicon
  macOS and an `.msi` for Windows x64. The macOS app is ad hoc signed, not notarized: try to open it, then allow it
  under System Settings > Privacy & Security > Open Anyway. The jars stay for Linux and macOS self-update; an
  installed app names a newer version in Settings > About but cannot install it.
- The desktop app can play the music to an external synth as well: launch it with `--midi NAME` to use the MIDI output
  whose name is or contains NAME (`--midi-list` prints them). Each note keeps its exact just-intonation pitch through a
  pitch bend on its own MPE channel, timed to sound with the built-in synth, and every note is ended when the app stops.
- A Dub genre (`--genre dub`): a slow pulse with node loops that drift in and out of phase and long echoes. Snapshot builds list it under Experimental; releases leave it out.
- A Genre button in the HUD and the spatial view's bar opens a list of genres. Picking one fades the music over to it
  in about eight seconds, with no cut, and the choice is kept for next time. `G` opens the list from a keyboard, and a
  TV remote moves through it with the D-pad. The button appears once there is more than one genre to choose from, and
  snapshot builds list experimental genres under their own heading.
- The desktop app can play with no window: `--headless` plays to the MIDI output named with `--midi` (or saved), with
  no sound card needed, to the speakers, or with `--stream [PORT]` as an audio stream on the local network that VLC,
  mpv or a browser can open. It suits a Raspberry Pi or server beside a node, and Ctrl-C or SIGTERM ends every note.
- A Melodic House genre (`--genre house`): a warm, steady groove under a looping melody that packets add notes to. Snapshot builds list it under Experimental; releases leave it out.
- A plain multi-channel MIDI export (`--range 2`) sets a General MIDI program on each channel by voice family, so the
  bass, stabs, pads, Choir and Bowed strings each play with their own patch.
- Settings has a MIDI output section on desktop: pick the output the music also plays to, choose whether the built-in
  synth plays along (it falls silent by default while an output plays), and set the release and the MIDI delay. The
  viewer's mute and volume reach the MIDI output too. On a wide window Settings shows its topics beside the one open.
- Dub, Trance and House send their tempo over MIDI: the `.mid` export follows it so a DAW's bars line up, and a
  live MIDI output sends timing clock (never Start or Stop) for synced arpeggiators and delays.
- `--mqtt [BROKER]` listens to an MQTT broker at launch, the public one when no broker follows, with `--mqtt-topic ROOT`
  for the root topic. Android takes the `mqtt` and `mqtt_topic` intent extras, and a headless run takes the flags too.
- An MQTT transport listens to a Meshtastic MQTT broker, the public one or your own, so the piece can play traffic
  from a region without a node of your own. Channels on the default key decrypt, and a PSK opens one private channel.
- Music generation is now a pluggable genre: `--genre` picks one across the app, headless mode, Android launch extras and the offline tools, and `--genre-list` on desktop prints them. Ambient is the only genre so far, and its sound is unchanged.
- Snapshots on Android take an adb hook that turns the scene's draw passes off by name, for timing what each costs
  on a device.
- Aether checks for a newer build of its own channel (releases or snapshots) at launch and then daily. When one is
  out, an Update button appears in the controls: Android downloads, verifies and installs it, and the desktop jar
  swaps itself and restarts. Store installs, iOS and the web build never update themselves.
- One node that sends far more often than the rest no longer takes over the sound and the scene: past a short burst,
  each node sounds and ripples at most about once every 20 seconds, and a node that keeps flooding is held back
  further. Its packets still count toward the mood. The Debug Panel shows how many were held back and from which
  nodes.
- A settings screen, opened from the cog on the connect screen, checks for an update on demand, and carries the project links and notices.
- Snapshot builds are their own app, Aether Snapshot, on Android and in the desktop installers, so one installs
  beside a release with its own settings. Each build updates only from its own channel, read from the project's
  GitHub releases.
- Snapshot builds log at debug level, share their recent log from Settings > About (Open log folder on desktop),
  and answer adb broadcasts that dump their state, check for an update or change the log level. `--log-level` sets
  the level on any build. Releases are unchanged.
- The Spatial view shows packet ripples and the encrypted-traffic haze, as the flat scene does: each ripple is a ring
  around its orb with the same stroke and dashes, and the haze is a faint glow behind the cloud.
- Web AR on a phone has the Android AR view's controls: a hint, and a camera brightness slider that starts dimmed and is
  remembered.
- On an Android XR headset the HUD's headset button opens the Spatial view natively: the cloud around you in a dark
  Full Space, standing on your node's ring with north where you face. Disconnect or Back closes it.
- On an Android phone or tablet the HUD's Spatial view opens the cloud in AR over the camera, standing on your node's
  ring with north where the phone faces. The first press asks for the camera and, if needed, installs Google Play
  Services for AR. Back closes it.
- The web build has a Spatial view in a browser with WebXR: the HUD's headset button opens the cloud around you in
  AR, or in VR where there is no passthrough. You stand on your own node's ring, with north straight ahead.
- Surround sound: choose 5.1 or 7.1 under Settings > Speakers, or launch with `--channels 5.1` or `--channels 7.1`, and Aether places each node around the room by its bearing from yours, with the reverb filling the rear speakers. It works on desktop, in headless mode and over `--stream`, and on Android and Android TV 13 and later (the `channels` launch extra) over HDMI or USB audio, or through Android's spatial audio, and on iPhone and iPad over HDMI or AirPlay, or through AirPods spatial audio, and in the browser on a device that reports that many channels (or with `?channels=5.1`). Settings > Speakers says which layout the output took. Any output with fewer channels plays stereo, which is unchanged.
- A Trance genre (`--genre trance`): a four-on-the-floor drive with an arpeggio that fills in as nodes are heard, and breakdowns when traffic thins. Snapshot builds list it under Experimental; releases leave it out.
- The web build connects over Bluetooth in Chrome and Edge: Choose a Bluetooth radio opens the browser's device
  chooser, and picking a radio connects.
- When Settings > About offers a newer build, a What's new list under the version says what changed since the
  running build, Added and Changed first, up to six lines.
- In the Spatial view on an Android XR headset the music plays as a sound field fixed in the room: nodes keep sounding from where they hang as you turn your head, all around you with Settings > Speakers at 5.1 or 7.1.

### Changed

- The ring at the center of the scene wears the connected node's own color.
- Aether has a new look and voice: the tagline is "Music for the mesh.", the name and headings are set in
  Instrument Serif with Instrument Sans for text, and the connect screen's wordmark reads æther.
- The connect screen, status line, and HUD use Meshtastic's terms: Network, Bluetooth, USB, and Demo Mode;
  devices rather than radios; and Connected or Disconnected rather than link states. Network uses the Wi-Fi icon,
  as in the Meshtastic Android app.
- Scenes with more than about a thousand nodes pack them closer instead of leaving many piled on top of each other.
- A build from source installs as its own Android app, Aether Dev (`org.meshtastic.aether.dev`), beside a release or
  a snapshot instead of replacing it.
- On Android the scene asks for the display's highest refresh rate, so a 120 Hz phone draws at 120 fps, and the node
  limit is judged against the rate the display reports instead of one guessed from frame times.
- Busy scenes draw faster: every orb's glow now goes to the GPU in a single draw.
- The faint lines between nodes now follow who actually heard whom, from your own node, MQTT gateways, neighbor reports
  and traceroutes. A clearer hearing draws a brighter line that pulls its nodes closer, and lines linger for a few
  minutes.
- The menu of named scene settings is now a brightness slider in the HUD, the scene's only light control: 0 to 100,
  blending from a true-black field for an OLED screen at the bottom to a bright one for a projector at the top. The sun
  inset in its track blacks the scene out, and a setting saved by an older build carries over.
- The HUD has a Settings button, so MIDI output, updates, and About open over the scene while it keeps playing.
- Disconnect shows the transport it ends: Wi-Fi off, Bluetooth disabled, or USB off, and a stop icon in Demo Mode.
- The volume slider follows an audio taper, so its steps sound even; the same position plays quieter than before
  below full volume.
- The HUD's status card leads with the key and mode and no longer repeats the app's name.
- Volume is one HUD button that opens a vertical slider in 5% steps. Tapping the speaker inset in its track mutes, and
  the slider closes on a tap outside it, on Esc, or after 4 seconds.
- The Drivers panel is now the Debug Panel in Settings, listed while a session plays, with the form section.
- A dot on the HUD's Settings button means a newer build is ready to install from Settings > About; the separate
  Update button is gone.
- A node's motif develops as it plays, a step at a time, and returns to its original form every eighth time; its
  first note stays its own chord tone, so it is still recognizable.
- A text message climbs through its sender's motif instead of one arpeggio shared by every sender.
- Connected to a node, the texture and tension also follow how crowded and noisy the air sounds to it, and failed
  deliveries add a little tension. Over MQTT nothing changes.
- The mix sits a little lower, near -16 LUFS on a busy mesh, so the limiter no longer flattens every peak and none passes -1 dBTP.
- The connect screen's link chooser shows each link's name beside its icon when the window has room, and a tooltip
  names an icon-only link. Unselected links stay visible on the form's card, the heading names the chosen link, and
  found radios and USB ports are a grouped list.
- The toolbar and Settings icons are Material Symbols, matching the link chooser.
- The log names the MQTT client id on each connect and the broker's reason code when it drops the link.
- The WebSocket pane is gone: the Network pane takes a `ws://` or `wss://` address as well as a host and port, and on
  web it takes only the WebSocket address. A saved WebSocket connection opens on Network.
- MQTT scenes are no longer held to 200 nodes: each device grows the scene for as long as it keeps its full frame rate. The packet limit is raised from 4 to 100 a second, and the music thins dense traffic instead of dropping it, with encrypted packets' breaths thinned hardest so they don't crowd out the notes.
- A choir voice joins the palette, and a node's answers and remembered phrases now play in its own voice. Only the
  node that relayed a packet answers it.
- The saved connection reconnects as soon as the app opens instead of after a 5 s countdown. Disconnect returns to
  the connect screen, and `--ask` still opens on it.
- Updates live in the version row of Settings > About: tap the version to check. A copy that cannot install an update itself, such as an installed desktop app, shows no Update button
  or download link.
- On a window 1200 dp wide or more, the Settings list is wider (412 dp), as Material 3 lays out large and
  extra-large windows.
- The phone AR view has the HUD's bar: volume, headphones, a brightness slider for the camera image, and a way back
  to the flat view. The cloud now follows the HUD's brightness and blackout while the view is open.
- The simulated mesh hears each node at a steady strength and route, and only a few nodes report the environment, as
  on a real mesh.
- On a busy mesh the harmony keeps its own pace and the bells no longer crowd the piece.
- Aether no longer measures a text message: nothing inside a message is read.
- On a mesh without weather sensors the reverb, detune and shimmer now move with the mesh itself instead of holding
  still, and chords change faster on a busy mesh and linger on a quiet one.
- The cloud's breathing, the orbs' drift and the anchor ring's pulse now quicken and slow with the mesh they hear, in
  the flat scene and the AR and headset views alike.
- On an Android XR headset the spatial view shows the same bar as the phone AR view, on a panel below your gaze. Its
  brightness slider lets the room show through, from the dark default up to full passthrough, and remembers the level.
- The web AR view's camera brightness slider moves in the HUD's 5% steps, and its icon blacks the camera out and back.

### Removed

- The `--look` launch flag (and the `look` intent extra on Android) is gone; `--brightness 0-100` sets the starting
  brightness instead.

### Fixed

- A screen reader can open the HUD from the scene, hears when the link drops, and on Android the HUD stays open
  while TalkBack is on.
- On a TV remote or keyboard, Up from the HUD toolbar reaches the update panel's Install button.
- An update download is announced once instead of at every percent, and a connect field names its own error.
- The controls hint reaches text contrast at every brightness, and the reconnect countdown reads a radio's name as written.
- The phone AR view keeps the cloud on screen when the room is too dark to track: it turns with the phone until
  there is light enough to hold it in place again, and the hint says why.
- The drone and pad carry on through the 20 s tick instead of dipping about 8 dB each time, so the bed no longer
  breathes on a fixed 20 s pulse.
- On Android the keyboard no longer closes itself as soon as you tap the Node host field, and both connect fields
  and their labels stay in view while it is open.
- Switching genres mid-session plays the new genre once the old one fades out, instead of going silent until the
  session restarts. Notes that fall due while the sound is muted are skipped rather than played late.
- The background gradient no longer bands on TVs and projectors whose GPU ignores dithering. On Android 13 and later, desktop, web and iOS it is also drawn in one pass instead of two.
- Halo glow is drawn as triangle fans with the glow fade in the vertex colors, which removes the faint horizontal lines the textured batch left.
- Hardened audio sinks, MIDI output, MQTT ingestion, spatial AR/XR views, headless audio streaming, and self-update handling against crashes, leaks, and long-session drift.
- A launch flag such as `--mqtt` or `--tcp` no longer replaces the saved connection, and after Disconnect the next
  launch opens on the connect screen with the saved connection filled in instead of reconnecting.
- The connect screen's link buttons are icons, so a label is never cut off on a narrow screen.
- On Android 17, Aether asks for the Nearby devices permission before a TCP or WebSocket link, which the system
  now needs to reach a node on the local network; without it the link hung on an empty scene.
- The scale now leans brighter or darker on a mesh without weather sensors, and a crowd of quiet nodes opens it to
  pentatonic as intended.
- The first minutes after connecting no longer make a steady mesh read as busy for the rest of the day.
- The encrypted haze and the push each packet gives the rotation follow the traffic instead of pinning at full on a
  busy mesh or broker.
- Distant packets echo on a mesh with the default hop limit, and a packet of unknown distance sounds at the mesh's usual
  distance.
- An orb's place in the cloud now agrees with where the music places its node.
- In MPE mode, drums go out on channel 16 at their General MIDI drum keys instead of playing as pitched notes on the
  melodic channels. The MPE zone is now channels 2 to 15.
- An MQTT reconnect, or any short burst of packets, no longer empties most of the scene: nodes now leave a few a
  second, and the node count shrinks only after frames stay slow.
- A mesh with no wind, light or pressure sensor no longer plays a constant hiss and octave shimmer or a fixed
  detune; the hiss follows the bed and stops in a rest.
- A low-battery node's wavering twin beats at no more than 2 Hz, so a weak battery is no longer the loudest cue.
- Live MQTT: a full node window now lets a new talker in once a member has been silent two minutes, so it keeps hearing the broker instead of going quiet.
- Chords tune each tone so its intervals are pure, so ii, v and bVII no longer carry a beating wolf fifth, and every
  session opens on the tonic chord and returns to it every few changes.
- The temperature color bell stays in the current scale, and no node plays a minor ninth over the chord root.
- The Android release build no longer crashes when a link connects: R8 miscompiled the music engine into a class
  the runtime refuses to load.
- The background gradient no longer jumps when the texture changes after hours of playback.
- At low brightness black pixels stay off for an OLED screen: the scene draws no dither there, and dithers by at most
  two code values instead of up to eight above it.
- Screen readers hear Settings as it works: topics read as buttons rather than radio buttons, the play-along control as
  a switch, and the pane titles and section labels as headings. Back has a tooltip on desktop and the web.
- The phone AR and headset views count toward the node limit: when the view's own frames slip, fewer nodes join,
  where before only the flat scene's frames were judged.
- On a television the connect screen no longer opens with a link type's tooltip stuck on screen. The link type
  buttons drop their tooltip, since the heading names the chosen one, and nothing takes focus until the first D-pad
  press.
- Settings installs an offered update, so a TV can update without the toolbar, and a TV is never sent to a download page it cannot open.
