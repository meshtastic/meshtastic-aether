# Instructions for Coding Agents

This project uses the [Kotlin Toolchain](https://kotlin-toolchain.org/) (a dedicated build tool for Kotlin) through the `./kotlin` wrapper. Run `./kotlin --help` to see the available commands, or `./kotlin <command> --help` to see command-specific options.

## Global constraints

- No dependency beyond the meshtastic-sdk, MQTTastic (`org.meshtastic:mqtt-client-*`, the MQTT transport's client), kotlinx-coroutines and JetBrains Compose (with its Navigation 3 UI, Material 3 adaptive, and components resources libraries; resources carry the bundled fonts), plus `androidx.activity` and Jetpack XR (`androidx.xr` scenecore, runtime, arcore) with the ARCore SDK (`com.google.ar:core`, which Jetpack XR's arcore already ships) in the Android entry point; anything else is written here on platform APIs, so every audio sink is `expect`/`actual` on platform APIs with no third-party audio library.
- Ported code is MIT, BSD, Apache-2.0 or public domain, with its notice in `NOTICE`. Never port Shadertoy code (non-commercial license), Faust `vital_rev` or `kb_rom_rev1` (GPL-3.0-only).
- `shared/src` (commonMain) is pure Kotlin and compiles for jvm, android, iosArm64, iosSimulatorArm64 and wasmJs.
- Time is the audio sample counter (`Long` frames); phases and clocks are `Double` or `Long`, never `Float`.
- The render loop allocates nothing and injects a tiny noise floor into feedback paths against denormals.
- Reverb is the Clouds topology (modulated Dattorro, 10-30 s tails), never Freeverb.
- No Locrian; weekday picks the key, time of day picks mode brightness, density, register and decay.
- A node's role picks the instrument family and its hardware model picks the voice within it (about 15 instruments); packet kind only changes articulation. Encrypted traffic is a pitchless Breath. `hopsTaken == null` means unknown distance, not direct.
- Mesh-driven parameters follow `docs/mesh-driven-parameters.md`: neutral values equal the constants they replaced, rotation is integrated state with comfort caps, and the clock skeleton (weekday key, time-of-day mode, hour chime, night dim, Form arc) stays.
- The app only listens: nothing is sent to the mesh or published to an MQTT broker, and the only network traffic is the link to the node or broker the person chose, the audio a headless `--stream` serves to whoever connects, and the update check: Android and desktop builds from CI read their own channel's newest release from GitHub's releases API (`releases/latest` for a release, `releases/tags/snapshot` for a snapshot) and, when it offers a newer build, that build's `update-notes.tsv`, and download the APK or jar it names only when the person asks to install. The phone AR view uses the camera only while it is open, and ARCore, not Aether, handles the frames and any Google Play Services for AR install.
- A real capture holds real names and positions, so captures stay local (`captures/` is ignored) and committed fixtures are synthetic.
- Check a wasm run by its `ERROR` lines as well as `Passed` and `Failed`: the browser runner stops a run at 30 s, so keep long renders in `shared/test@jvm`.
- Commits are Conventional, signed off (`git commit -s`), carry no attribution trailers, and the license is GPL-3.0-or-later.

## Branding rules

- [`docs/brand.md`](docs/brand.md) is the brand spec: voice, terminology, wordmark, type, color, shape, motion, and icons. A change to any of them updates it in the same PR.
- Colors come from the brand palette in the design standards (`design/standards`, section 7), and `shared/test/theme/PaletteSourceTest.kt` enforces it.
- UI icons are Material Symbols Rounded path data (weight 400, unfilled), embedded through `symbol()` in `LinkIcons.kt` and `HudIcons.kt` and listed in `NOTICE`; never hand-draw one, and take the path from the symbol's Android XML (its 0..960 box).
- The icon is its own glyph with the Meshtastic M mark on its orb. The mark is the official artwork (`meshtastic/design` `logo/svg`, kept as `M_MARK_PATH` in `AetherGlyph.kt` and as paths in `branding/*.svg` and the Android vectors): scale and place it only, in the dark-on-green colorway; never redraw, distort or recolor it.
- `branding/*.svg` are the sources, and `scripts/icons.sh` regenerates every raster asset; the Android icon is hand-ported XML.
- The theme is dark-only, a documented waiver of the light theme and dynamic color.
- Type is Instrument Serif (display and headline) and Instrument Sans (title, body, label), bundled in `shared/composeResources/font` under the OFL and built into the scale in `AetherType.kt`. Screens take styles from `MaterialTheme.typography`, never a font or a `fontStyle` of their own, and shapes are the stock M3 scale.
- Strings use Meshtastic's terms (`docs/brand.md`, Terminology): node or device, never radio; connection and transport, never link; Network, Bluetooth, USB, and Demo Mode. Public copy says the piece is shaped by the packets heard on the air and never lists which packet fields move what.
- The app is called `Aether` in every string, title, manifest and doc, never `Meshtastic Aether`. The wordmark artwork may set the name as æther (`WORDMARK`, the one place the ligature appears); it is exposed as Aether, and every other string stays Aether. `Meshtastic` names the network, the project and the mark, with the trademark line in the README. Identifiers keep the long form: `org.meshtastic.aether`, the `meshtastic-aether` repository and artifact names, and the `MeshtasticAether` log folder and Android log tag.

## Behavior that holds

- With zero packets the composer still emits notes and controls: the autonomous piece sounds complete alone.
- 200 packets in one second keep ornaments under the slot cap, and nothing queues past its TTL.
- A reconnect emits no `PacketHeard` during warm-up, whether the packets come from the `nodes` snapshot or from retained handshake packets.
- A node with no name, no position, null SNR and `hopsTaken == null` sounds at middle distance, center pan and mid velocity, without a crash.
- A flat or single-sample weather range never produces a NaN, and a day rollover changes the key once, on a chord boundary, with no density step above 0.1.

## Architecture

`MeshSource` -> `Composer` -> `Synth` -> `AudioSink`. `visual` and `ui` read the engine; nothing flows back.

The `engine` module holds `mesh`, `mood`, `music`, `synth`, `audio`, `midi` and `log`, with no Compose and no UI; `shared` exports it and adds the Compose side (`visual`, `ui`, `theme`, the app shell) plus the link pickers (`ble`, `serial`) and `update`. A test double one module's tests need from the other's is copied, because test sources are not shared across modules.

- `engine/src/mesh`: `MeshEvent` and the sources (SDK, MQTT, simulated, demo, replay) plus the packet, payload and telemetry mappers. Nothing downstream sees a protobuf. `MqttMeshSource` reads ServiceEnvelopes through `MqttMapper`, which de-duplicates a packet relayed by several gateways, decrypts channels whose key it holds (`ChannelCrypto.kt`: a pure-Kotlin AES-CTR, the firmware's PSK expansion, channel hash and nonce; the browser has no synchronous AES), and builds `NodeSeen` from NodeInfo, Position and map report packets, since a broker has no node database. `NodeWindow` holds the firehose to a local mesh's size (200 nodes, about 4 packets a second), and decoding runs on `Dispatchers.Default`. It sends no `Self` and no warm-up; `shared/src/ui/MqttLink.kt` is the MQTTastic client, which never publishes.
- `engine/src/mood`: `MeshMood` folds events into slow, self-normalized signals and the rotation target; `ParamValues` is the immutable result that the composer, scene and overlay read, with a value, unit and driver per parameter and the rotation direction and its strength. Neutral equals the constants it replaced.
- `engine/src/music`: the pure, deterministic `Composer` (theory, harmony, form, day, weather, ornaments); mesh activity, SNR and channel utilization come from `MeshMood`, not a separate crowd model. It schedules by sample frame.
- `engine/src/synth`: pure Kotlin DSP; `Synth` renders `NoteEvent`s and `Texture` changes to stereo float blocks.
- `engine/src/audio`: `AudioSink` plus the block pump; `engine/src@<platform>/audio` holds the per-platform output. `playbackTimestamp()` pairs the playback frame with the monotonic time it was read, for the MIDI clock.
- `engine/src/midi`: MIDI output. `MidiMapper` sends each `NoteEvent` as the nearest key plus a pitch bend on an MPE member channel that carries only that offset (bend range 48, or 2 for plain channels): the bend leads the note by 50 ms, a sounding channel is never re-bent, bed re-strikes carry on as the synth's do, and a note that cannot get a channel at its bend falls back to the nearest one, counted. `MidiClock` maps a frame to when the sink plays it; `MidiLiveOutput` drains the mapper 100 ms behind the frame the engine has rendered onto a `MidiOutput`, which on desktop is `javax.sound.midi` with a send thread and a shutdown hook that ends the notes it sent (no output elsewhere yet). `StandardMidiFile` writes the `tools` export.
- `shared/src/ui`: `AmbientEngine` (owns the clock, composer, synth and sink, and opens the MIDI output `EngineOptions` names when it runs; each tick carries `composer.params()` to the scene and the overlay's Drivers panel; feeds `Coverage` and logs its line), connect screen, controls, the HUD overlay, Settings (a list of topics, each a detail pane).
- `shared/src/App.kt` and `AppNav.kt`: the screens are a Navigation 3 back stack of `Screen` keys (a `mutableStateListOf`, no saved state) that follows the session, so the scene stands alone while one plays. Settings is a list-detail scene from `adaptive-navigation3`; the strategy and the panes read one `calculatePaneScaffoldDirective(currentWindowAdaptiveInfoV2())`, which from Large widths (1200 dp) widens the list pane to 412 dp; with no extra pane, Settings stays two panes there.
- `shared/src/visual`: scene model and drawing, driven by the engine's events and the sink's playback frame. `SpatialFrame` is the same cloud for a headset or AR view, which has no `DrawScope`: flat sprite and line arrays in metres around a viewer standing on the anchor (x right, y up, north at -z, floor at y 0), drawn additively. Ripples are rings (centre, radius, stroke width, dashes) that each host draws facing the eye: `spatial.js`'s ring shader, copied into the phone host, and `SpatialMesh`'s annuli. The haze leads the sprites so an ordered renderer keeps it behind the orbs. A host offers the view through `HostWindow.onEnterSpatial` and ends it when the `SpatialSource` closes with the session. `webApp/resources/spatial.js` is the WebXR host; in a phone's AR session it adds a DOM overlay with the hint and the camera brightness slider, which follows `ViewLight` (5% steps, the icon blacks out and restores, only the level is saved), dimming the camera by clearing to translucent black, and a headset's passthrough gets neither. `androidApp/src/XrSpatial.kt` is the Android XR host: SceneCore has no additive blend, lines or sprites, so `SpatialMesh` turns the frame into premultiplied fans and ribbons that face the eye, uploaded into one dynamic mesh each frame over a dark environment. The view shows `SpatialHudPanel` (the phone's bar) on a `PanelEntity` parented to the cloud's root, its `ViewLight` on the passthrough opacity; a panel's `ComposeView` sits outside the activity's window, so it takes the activity as its lifecycle and saved-state owner. It needs spatial API 3 (an API 1 system aborts on the first mesh update), makes its XR session on the first press, and R8 needs `androidApp/r8/extensions-xr-1.5.0.jar` as a library jar or the release build aborts at session creation. `androidApp/src/PhoneArSpatial.kt` is the phone and tablet host, on ARCore's own `Session` (Jetpack XR's phone runtime keeps the camera image internal): a GLES3 surface over the app draws the camera image dimmed, then `spatial.js`'s shaders additively, hung from an anchor under the phone and moved once onto the first tracked floor. While ARCore can't track (a dark room, a blank wall), `shared/src/visual/OrientationHold.kt` keeps the cloud in view on the phone's game rotation vector from the last tracked camera, and a new anchor keeps the cloud where the hold left it once tracking returns. Nothing calls ARCore before the first press, which checks support, asks for the camera and installs Google Play Services for AR when missing; every refusal closes the source so the button opens again.
- `engine/src/log`: `Log` with a file sink on desktop, logcat on Android; `Log.d(tag) { ... }` builds its line only at debug level, and `describeEvent` is the per-event debug line, which never carries a node's name, position or text. `shared/src/debug`: `Diagnostics`, on in snapshot and local builds and never in a release (debug level by default, the recent lines Android's Share log sends, Settings > About's log export, and the adb hooks `androidApp/src/DebugReceiver.kt` takes behind the DUMP permission); a snapshot stays R8 and non-debuggable. `docs/troubleshooting.md` lists the hooks.
- `shared/src/update`: `Channel` (`BuildInfo` is generated by `plugins/build-info`), `PublishedBuild`, read from GitHub's release object (its title `Snapshot <label> (build <code>)` or `Aether <label> (build <code>)`, the files named `aether-<label>-…` and the SHA-256 `digest` GitHub records for each; `Json.kt` is the small reader), the `update-notes.tsv` that About's What's new list reads (`scripts/update-notes.sh` writes it, each changelog bullet at the build code its fragment landed in) and the `Updater` contract; `src@updatable` (jvm and android) fetches and verifies, `src@android` installs through `PackageInstaller` (never for an app store install), `src@jvm` swaps the executable jar and restarts (never for an app installed from a deb, dmg or msi, which `jpackage.app-path` marks). iOS, the web and local builds have no updater. `AETHER_UPDATE_RELEASE` points the check at another release object, with its files beside it, for testing. A build follows only its own channel: a snapshot is its own app (`org.meshtastic.aether.snapshot`, "Aether Snapshot", stamped by `scripts/stamp-build.sh`; its own deb, bundle id and msi upgrade code from `scripts/package-desktop.sh`; its own Preferences node on desktop), so there is no channel switch.
- Headless (`shared/src@jvm/Headless.kt`, from `desktopApp`'s `--headless` before any AWT): `headlessPlan` resolves the flags and saved settings into a connection, the MIDI choices and an optional stream port, or a refusal (exit 2); the run is a `SessionHost` on a `runBlocking` thread, ended by a shutdown hook. MIDI alone runs on `ClockSink` (wall-clock frames, no sound card) with `EngineOptions.builtInSynth` false, so the synth is never scheduled or rendered; `--stream` taps `ClockSink`'s blocks into `AudioStreamServer`, an endless WAV over the JDK's `HttpServer` (which is why `jdk.httpserver` is in the jlinked runtime) that allocates nothing per block and drops a listener two seconds behind.
- Apps: `desktopApp`, `androidApp`, `iosApp`, `webApp`. `SessionHost` runs the session (engine, link, master volume, fade-in and a system pause) outside any composition; `Running` shows it. Desktop, iOS and web tie it to their window. Android keeps one for the process, so the session outlives the activity, and a `mediaPlayback` foreground service (`PlaybackService`) holds the process while it runs and offers it to the system media controls. Tools: `tools` (offline render, analyze, video and MIDI export), `blescan` (Bluetooth scan check).
- `plugins/build-info`: a local Toolchain plugin that generates `BuildInfo` into `shared` from `AETHER_BUILD_LABEL`, `AETHER_BUILD_CODE` and `AETHER_BUILD_CHANNEL`, set together in CI; unset, a build is `dev`, code 0, channel `DEV`.
- `plugins/detekt`: the Toolchain's detekt plugin, applied through `detekt.module-template.yaml` to the modules with a JVM target (`engine`, `shared`, `desktopApp`, `tools`, `blescan`). It reads a module's JVM sources, so `src@android`, `src@ios` and `src@wasmJs` go unchecked. `detekt.yml` keeps detekt's defaults except settings that fit a rule to this project: a finding is fixed in code, never baselined or switched off. A `@Suppress` sits only on the one expression it covers, with a comment saying why (two catch-all boundaries today).

The contracts `MeshEvent.kt`, `NoteEvent.kt` and `AudioSink.kt` change only on purpose, with every consumer updated.

Launch flags: `--demo`, `--replay`, `--tcp host[:port]`, `--serial PORT`, `--ask`, `--fullscreen`, `--look standard|projector|oled`, `--midi NAME`, `--log-level debug|info|warn|error` (`shared/src/ui/LaunchArgs.kt`), and on desktop `--midi-list` (`desktopApp/src/main.kt` prints the outputs and exits) and `--headless` with `--stream [PORT]` (`docs/headless.md`); `--ask` shows the connect screen and ignores the saved link and any `--demo`, `--replay`, `--tcp` or `--serial`, and `--midi` names the output in place of the saved one. Volume, mute, the headphone mode, the look and the MIDI choices persist in `Settings`; the master fades in over 3 s each session. Android takes the same flags as intent extras (`launchArgsFrom` in `androidApp/src/MainActivity.kt`). Deep links (`meshtastic://aether/connections?address=…`, the same paths on `aether.meshtastic.org`) follow meshtastic-android's connection links: `parseDeepLink` in `shared/src/ui/DeepLink.kt` reads them, a launch link works like `--ask` plus a question (`launchPrompt`), and a link to the open Android window goes through `IncomingLinks`. The https form needs `webApp/resources/.well-known/assetlinks.json` to list each signing key, and `scripts/stamp-build.sh` points a snapshot's https filter at the snapshot host; the Vercel route that serves `/connections` lives in `.github/actions/vercel-deploy/action.yml`.

## UI rules

- Material3 is `org.jetbrains.compose.material3:material3:1.12.0-alpha03` in `libs.versions.toml`, because the Expressive APIs are public only in the 1.12 line, which pairs with Compose 1.12.2; 1.9.0 had them internal. Bump it with Compose, never alone.
- Expressive opt-ins are file-level (`@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)`), never in a build flag.
- The theme is `MaterialExpressiveTheme` with `MotionScheme.standard()`: no overshoot, and the toolbar keeps its standard colors so a saturated slab never burns in.
- UI colors come from `MaterialTheme` roles, never hardcoded values; only the scene reads `LocalAmbientPalette`.
- A user-visible change adds a fragment to `changelog.d/` (`scripts/changelog.sh check` validates it); never edit `CHANGELOG.md` or the manifest versions by hand, the release cut does both (`RELEASING.md`). Never commit a stamped Android `versionCode`: CI writes it (`scripts/stamp-build.sh`).
- Test names in `shared/test` take no commas or parentheses: Kotlin/Native rejects them, and only the iOS test compile shows it. Check with `grep -rn 'fun \`[^\`]*[,()][^\`]*\`' shared/test/`.
- Compose UI tests live in `shared/test@jvm` (`androidx.compose.ui.test.v2.runComposeUiTest`), and no check may need them on wasm. A running session animates forever, so a test cannot wait for it to go idle: test the pieces (`HostCommands`, the chooser, the countdown) on their own.
- Host menus and Back call `AppCommands` and the shared key path (`perform`), never their own copies of an action, so the two-press disconnect and the haptics apply everywhere. The system media controls are the one exception: they call `SessionHost.stop` and `pause` directly, without confirmation, since no window may be open.
- Desktop installers: the Toolchain only builds the executable jar, so `scripts/package-desktop.sh` wraps it with `jpackage` into a deb, dmg or msi on the matching CI runner, jlinking the JBR the Toolchain downloaded. Icons are in `desktopApp/packaging` (`scripts/icons.sh` regenerates the icons). The deb's t64 dependency names are rewritten so it installs on Debian 12 and Raspberry Pi OS; the dmg gets the Bluetooth and local-network usage strings (macOS ends an app that uses BLE without them) and is signed ad hoc, not notarized.
- The desktop app runs on JetBrains Runtime (`settings.jvm.jdk.distributions: [jetbrains]` in `desktopApp/module.yaml`); libraries, tests and Android use the Toolchain default.
- The HUD is hidden while idle: it draws nothing until opened and closes itself after 15 s (60 s with Drivers open).

## Commands

```sh
./kotlin build                          # every target that compiles on this OS
./kotlin test -m engine -m shared -p jvm   # engine and shared tests; add -p wasmJs when either changed
./kotlin test -m tools -p jvm
./kotlin test -m build-info             # the BuildInfo generator
./kotlin check detekt                   # lint and ktlint formatting; CI fails on any finding
./kotlin do formatKotlin                # apply ktlint's fixes to the sources detekt reads
scripts/coverage.sh                     # JVM tests of engine, shared and tools under JaCoCo; CI fails under 85% of lines
./kotlin run -m desktopApp
./kotlin run -m tools -- sparse 1 /tmp/sparse.wav
./kotlin run -m tools -- video 90 /tmp/demo.mp4      # needs ffmpeg
./kotlin run -m tools -- midi 3600 /tmp/mesh.mid
./kotlin run -m blescan -- 15
```

iOS builds only on a Mac: `./kotlin build -m iosApp`.

## One build at a time

Run one `./kotlin` build or test at a time per checkout, with `KOTLIN_CLI_NO_WELCOME_BANNER=1` for clean output. Agents that share a checkout serialize on a lock every one of them uses (`flock <lock file> ./kotlin <args>`), edit only the paths they were given, and leave staging and commits to whoever coordinates them.

## Test rules

- Test names are backtick sentences without commas or parentheses (Kotlin/Native).
- A test names the regression it catches. Expected values come from music theory, the design documents, the proto or the design standards, never from running the code under test.
- Mutate each change's plausible bugs on a scratch copy, confirm each new test fails, restore from a `.bak`.
- Test fixtures are Kotlin constants: tests cannot read files on the iOS simulator.

## UI Development

Use the Compose Hot Reload MCP server to develop and validate UI changes. It shortens the feedback loop compared with an emulator or simulator, and it provides tools for interacting with the app, capturing screenshots and inspecting the composable semantic tree. Run `./kotlin compose-hot-reload-mcp-server --help` to learn how to configure the MCP server. Prefer headless mode when available. The app must run in `--compose-hot-reload` mode for the MCP server to attach. Use `./kotlin run --help` to learn more.

Before changing UI code, start the app in the background (`./kotlin run -m <compose-hot-reloadable-module> --compose-hot-reload`), then call the MCP `status` tool. Repeat `status` until it reports `connected: true` (the first build can take minutes). `status` is the only readiness signal: do not tail or grep the run log and do not write sleep loops. If startup fails, check `lastError` in `status` and the MCP `get_logs` tool.

Once connected, edit the UI and apply changes with MCP `reload` (or `await_reload` if `buildContinuous: true`).
