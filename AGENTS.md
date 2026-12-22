# Instructions for Coding Agents

This project uses the [Kotlin Toolchain](https://kotlin-toolchain.org/) (a dedicated build tool for Kotlin) through the `./kotlin` wrapper. Run `./kotlin --help` for the commands, or `./kotlin <command> --help` for a command's options. `AGENTS.md` is the single source of truth for agent instructions (`CLAUDE.md` imports it).

## Global constraints

- No dependency beyond the meshtastic-sdk, MQTTastic (`org.meshtastic:mqtt-client-*`, the MQTT transport's client), kotlinx-coroutines and JetBrains Compose (with its Navigation 3 UI, Material 3 adaptive, and components resources libraries; resources carry the bundled fonts), plus `androidx.activity` and Jetpack XR (`androidx.xr` scenecore, runtime, arcore) with the ARCore SDK (`com.google.ar:core`, which Jetpack XR's arcore already ships) in the Android entry point; anything else is written here on platform APIs, and every audio sink is `expect`/`actual` with no third-party audio library.
- Ported code is MIT, BSD, Apache-2.0 or public domain, with its notice in `NOTICE`. Never port Shadertoy code (non-commercial license), Faust `vital_rev` or `kb_rom_rev1` (GPL-3.0-only).
- `engine/src` (commonMain) is pure Kotlin with no Compose or UI; `shared/src` (commonMain) holds the Compose Multiplatform UI. Both compile for jvm, android, iosArm64, iosSimulatorArm64 and wasmJs.
- `allWarningsAsErrors: true` is enforced across all modules (`common.module-template.yaml`). Use `kotlin.concurrent.atomics` (`AtomicInt`, `AtomicLong`, `ExperimentalAtomicApi`) in multiplatform and iOS code instead of legacy `kotlin.concurrent.Atomic*`, `kotlin.time.Clock` instead of `kotlinx-datetime`, and `NavigationBackHandler` (`navigationevent-compose`) instead of deprecated `BackHandler`.
- Time is the audio sample counter (`Long` frames); phases and clocks are `Double` or `Long`, never `Float`.
- The render loop allocates nothing and injects a tiny noise floor into feedback paths against denormals.
- Reverb is the Clouds topology (modulated Dattorro), never Freeverb. Each genre sets its own tail range: Ambient's long washes run tens of seconds, and the beat genres use rooms of a few seconds.
- No Locrian; weekday picks the key, time of day picks mode brightness, density, register and decay.
- A node's role picks the instrument family and its hardware model picks the voice within it (about 15 instruments); packet kind only changes articulation. Encrypted traffic is a pitchless Breath. `hopsTaken == null` means unknown distance, not direct.
- Mesh-driven parameters follow `docs/mesh-driven-parameters.md`: neutral values equal the constants they replaced, rotation is integrated state with comfort caps, and the clock skeleton (weekday key, time-of-day mode, hour chime, night dim, Form arc) stays.
- The app only listens: nothing is sent to the mesh or published to an MQTT broker, and the only network traffic is the connection to the node or broker the person chose, the audio and video a headless `--stream` serves to whoever connects or `--video-to` pushes to the URL given, the strip's pixels as DDP over UDP to the WLED controller the person named (`--wled` or Settings > Lights, desktop, headless and Android only), and the update check: Android and desktop builds from CI read their own channel's newest release from GitHub's releases API (`releases/latest` for a release, `releases/tags/snapshot` for a snapshot) and, when it offers a newer build, that build's `update-notes.tsv`, and download the APK or jar it names only when the person asks to install. The phone AR view uses the camera only while it is open, and ARCore, not Aether, handles the frames and any Google Play Services for AR install.
- A real capture holds real names and positions, so captures stay local (`captures/` is ignored) and committed fixtures are synthetic.
- Check a wasm run by its `ERROR` lines as well as `Passed` and `Failed`: the browser runner stops a run at 30 s, so keep long renders in `engine/test@jvm` or `shared/test@jvm`.
- Commits are Conventional, signed off (`git commit -s`), and the license is GPL-3.0-or-later. Never add attribution (no `Co-Authored-By` trailers, "Generated with" notes, or tool/agent mentions) to commits, PR descriptions, code, comments or docs.
- Never force-push `main`, amend published commits, commit secrets/keystores/captures/`*.bak`/stamped Android `versionCode`, or edit `CHANGELOG.md` directly.

## Branding rules

- [`docs/brand.md`](docs/brand.md) is the brand spec: voice, terminology, wordmark, type, color, shape, motion, and icons. A change to any of them updates it in the same PR.
- Colors come from the brand palette in the design standards (`design/standards`, section 7), and `shared/test/theme/PaletteSourceTest.kt` enforces it.
- UI icons are Material Symbols Rounded path data (weight 400, unfilled), embedded through `symbol()` in `LinkIcons.kt` and `HudIcons.kt` and listed in `NOTICE`; never hand-draw one, and take the path from the symbol's Android XML (its 0..960 box).
- The icon is its own glyph with the Meshtastic M mark on its orb. The mark is the official artwork (`meshtastic/design` `logo/svg`, kept as `M_MARK_PATH` in `AetherGlyph.kt` and as paths in `branding/*.svg` and the Android vectors): scale and place it only, in the dark-on-green colorway; never redraw, distort or recolor it.
- `branding/*.svg` are the sources, and `scripts/icons.sh` regenerates every raster asset; the Android icon is hand-ported XML.
- The theme is dark-only, a documented waiver of the light theme and dynamic color.
- Type is Instrument Serif (display and headline) and Instrument Sans (title, body, label), bundled in `shared/composeResources/font` under the OFL and built into the scale in `AetherType.kt`. Screens take styles from `MaterialTheme.typography`, never a font or a `fontStyle` of their own, and shapes are the stock M3 scale.
- Strings use Meshtastic's terms (`docs/brand.md`, Terminology): node or device, never radio; connection and transport, never link or link type; Network, Bluetooth, USB, MQTT, and Demo Mode; Debug Panel, never Drivers as a user-facing name. Public copy says the piece is shaped by the packets heard on the air and never lists which packet fields move what.
- The app is called `Aether` in every string, title, manifest and doc, never `Meshtastic Aether`. The wordmark artwork may set the name as æther (`WORDMARK`, the one place the ligature appears); it is exposed as Aether, and every other string stays Aether. `Meshtastic` names the network, the project and the mark, with the trademark line in the README. Identifiers keep the long form: `org.meshtastic.aether`, the `meshtastic-aether` repository and artifact names, and the `MeshtasticAether` log folder and Android log tag.

## Behavior that holds

- With zero packets the composer still emits notes and controls: the autonomous piece sounds complete alone.
- 200 packets in one second keep ornaments under the slot cap, and nothing queues past its TTL.
- A reconnect emits no `PacketHeard` during warm-up, whether the packets come from the `nodes` snapshot or from retained handshake packets.
- A node with no name, no position, null SNR and `hopsTaken == null` sounds at middle distance, center pan and mid velocity, without a crash.
- A flat or single-sample weather range never produces a NaN, and a day rollover changes the key once, on a chord boundary, with no density step above 0.1.

## Architecture

`MeshSource` -> `MusicComposer` -> `MusicSynth` -> `AudioSink`. `visual` and `ui` read the engine; nothing flows back.

- `engine`: mesh sources, mood, music contracts and theory, synth primitives, audio, MIDI, WLED light and log. No Compose, no UI, and nothing past `engine/src/mesh` sees a protobuf.
- `genre-*`: each pairs a `MusicComposer` with a `MusicSynth` under `MusicGenre`, on `engine` alone; `shared` registers them in `Genres`.
- `visual-api`: the contract a visual draws through, on `engine` with no Compose. `visual-*` are the visuals, on `visual-api` alone, registered in `Visuals`; `visual-template` is built and tested but never registered.
- `shared`: the Compose side (hosts, `ui`, `theme`, the app shell), device pickers, `update` and headless. Apps are `desktopApp`, `androidApp`, `iosApp` and `webApp`; `tools` renders offline and `blescan` checks Bluetooth.
- `plugins/detekt` is vendored from [meshtastic/kmp-toolchain](https://github.com/meshtastic/kmp-toolchain): change it there. A finding is fixed in code, never baselined or switched off.
- A test double one module's tests need from another's is copied, because test sources are not shared across modules.

The contracts `MeshEvent.kt`, `NoteEvent.kt` and `AudioSink.kt` change only on purpose, with every consumer updated.

[`docs/architecture.md`](docs/architecture.md) describes each module, the spatial hosts, the updater, headless and every launch flag. Read the part for the module you are changing, and update it in the same PR.

## UI rules

- Material3 is `org.jetbrains.compose.material3:material3`, pinned as `compose-material3` in `libs.versions.toml` to the line that pairs with the Compose in `common.module-template.yaml`, because the Expressive APIs are public only from 1.12; 1.9.0 had them internal. Bump it with Compose, never alone.
- Material 3 1.13 left `LoadingIndicator` and `MaterialShapes` (and its `toShape` and `toPath`) under `@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)` (opt-ins are file-level, never in a build flag); `TooltipBox`, `ExposedDropdownMenu` and the like still need `@OptIn(ExperimentalMaterial3Api::class)`.
- The theme is `MaterialExpressiveTheme` with `MotionScheme.standard()`: no overshoot, and the toolbar keeps its standard colors so a saturated slab never burns in.
- UI colors come from `MaterialTheme` roles, never hardcoded values; only the scene reads `LocalSceneLight`.
- A user-visible change adds a fragment to `changelog.d/` (`scripts/changelog.sh check` validates it); never edit `CHANGELOG.md` or the manifest versions by hand, the release cut does both (`RELEASING.md`). Never commit a stamped Android `versionCode`: CI writes it (`scripts/stamp-build.sh`).
- Test names in `engine/test` and `shared/test` take no commas or parentheses: Kotlin/Native rejects them, and only the iOS test compile shows it. Check with `grep -rn 'fun \`[^\`]*[,()][^\`]*\`' engine/test/ shared/test/`.
- Compose UI tests live in `shared/test@jvm` (`androidx.compose.ui.test.v2.runComposeUiTest`), and no check may need them on wasm. A running session animates forever, so a test cannot wait for it to go idle: test the pieces (`HostCommands`, the chooser, the connect banner) on their own.
- Host menus and Back call `AppCommands` and the shared key path (`perform`), never their own copies of an action, so the two-press disconnect and the haptics apply everywhere. The system media controls are the one exception: they call `SessionHost.stop` and `pause` directly, without confirmation, since no window may be open.
- Desktop installers: the Toolchain only builds the executable jar, so `scripts/package-desktop.sh` wraps it with `jpackage` into a deb and an AppImage, a dmg or an msi on the matching CI runner, jlinking the JBR the Toolchain downloaded. The AppImage is jpackage's app-image packed by appimagetool, both it and its runtime pinned by SHA-256 in the script; a release or snapshot one embeds AppImageUpdate information for its channel's GitHub release (`latest` or `snapshot`) and ships an `.AppImage.zsync` beside it. Icons are in `desktopApp/packaging` (`scripts/icons.sh` regenerates the icons). Linux builds on x64 and arm64 runners. jpackage names the deb's dependencies from the libraries installed on the runner, so the build job installs them first and the script refuses a deb without `libasound2`; the t64 names are rewritten so it installs on Debian 12 and Raspberry Pi OS, and the menu calls in `postinst` and `prerm` tolerate a system with no menu; the dmg gets the Bluetooth and local-network usage strings (macOS ends an app that uses BLE without them) and is signed ad hoc, not notarized.
- The desktop app runs on JetBrains Runtime (`settings.jvm.jdk.distributions: [jetbrains]` in `desktopApp/module.yaml`) and keeps desktop `WindowState` on stable v1 (`androidx.compose.ui.window`) while `window.v2` remains experimental; libraries, tests and Android use the Toolchain default.
- The HUD is hidden while idle: it draws nothing until opened and closes itself after 15 s.
- Reduced motion follows the OS (`visual-api/src/visual/ReducedMotion.kt`, which each app keeps current: `MainActivity.onResume` on Android, `ViewController.kt` on iOS, `DesktopMotion` in `shared/src@jvm` on macOS and GNOME, `prefers-reduced-motion` in `webApp/src/main.kt`). `AmbientEngine` hands it to `SceneModel.reducedMotion` each tick; visuals size ripples by `spread` and turn by `turnScale`, so the flat scene and every spatial view follow it, and the HUD drops its slide.

## Commands

```sh
./kotlin build                          # every target that compiles on this OS
./kotlin test -m engine -m genre-ambient -m genre-dub -m genre-trance -m genre-house -m genre-lofi -m genre-holiday -m genre-fireplace -m visual-api -m visual-ambient -m visual-constellation -m visual-template -m visual-holiday -m visual-fireplace -m visual-strands -m visual-contour -m shared -p jvm   # add -p wasmJs when any changed
./kotlin test -m tools -p jvm
./kotlin test -m build-info             # the BuildInfo generator
./kotlin check detekt                   # lint and ktlint formatting; CI fails on any finding
./kotlin do detektFormat                # apply ktlint's fixes to the sources detekt reads
scripts/coverage.sh                     # JVM tests of engine, the genre and visual modules, shared and tools under JaCoCo; CI fails under 85% of lines
./kotlin run -m desktopApp
./kotlin run -m tools -- sparse 1 /tmp/sparse.wav
./kotlin run -m tools -- video 90 /tmp/demo.mp4      # needs ffmpeg
./kotlin run -m tools -- midi 3600 /tmp/mesh.mid
./kotlin run -m blescan -- 15
```

iOS builds only on a Mac: `./kotlin build -m iosApp`.

## Before finishing

- Run `./kotlin check detekt`, `./kotlin test -m engine -m genre-ambient -m genre-dub -m genre-trance -m genre-house -m genre-lofi -m genre-holiday -m genre-fireplace -m visual-api -m visual-ambient -m visual-constellation -m visual-template -m visual-holiday -m visual-fireplace -m visual-strands -m visual-contour -m shared -p jvm` (plus `-m tools -p jvm` when `tools` changed and `-p wasmJs` checking for `ERROR` lines when `engine`, `genre-*`, or `shared` changed), and `./kotlin build` (which verifies Android, iOS on macOS, WasmJs and `-Werror` outside detekt's JVM scope).
- Run `scripts/changelog.sh check` if a fragment was added or changed, and `grep -rn 'fun \`[^\`]*[,()][^\`]*\`' engine/test/ genre-ambient/test/ genre-dub/test/ genre-trance/test/ genre-house/test/ genre-lofi/test/ genre-holiday/test/ genre-fireplace/test/ visual-api/test/ visual-ambient/test/ visual-constellation/test/ visual-template/test/ visual-holiday/test/ visual-fireplace/test/ visual-strands/test/ visual-contour/test/ shared/test/` when adding tests.

## One build at a time

Run one `./kotlin` build or test at a time per checkout, with `KOTLIN_CLI_NO_WELCOME_BANNER=1` for clean output. Agents that share a checkout serialize on one shared lock (`flock <lock file> ./kotlin <args>` on Linux, or an atomic `mkdir` lock on macOS where `flock` is not installed by default), edit only the paths they were given, and leave staging and commits to whoever coordinates them.

## Test rules

- Test names are backtick sentences without commas or parentheses (Kotlin/Native).
- A test names the regression it catches. Expected values come from music theory, the design documents, the proto or the design standards, never from running the code under test.
- Mutate each change's plausible bugs on a scratch copy, confirm each new test fails, then restore from the `.bak` and remove it.
- Test fixtures are Kotlin constants: tests cannot read files on the iOS simulator.

## UI Development

Use the Compose Hot Reload MCP server to develop and validate UI changes. It has a shorter feedback loop than an emulator or simulator and provides tools to interact with the app, capture screenshots and inspect the composable semantic tree. Run `./kotlin compose-hot-reload-mcp-server --help` to learn how to configure the MCP server. Prefer headless mode when available. The app must run in `--compose-hot-reload` mode for the MCP server to attach. Use `./kotlin run --help` to learn more.

Before changing UI code, start the app in the background (`./kotlin run -m <compose-hot-reloadable-module> --compose-hot-reload`), then call the MCP `status` tool. Repeat `status` until it reports `connected: true` (the first build can take minutes). `status` is the only readiness signal: do not tail or grep the run log and do not write sleep loops. If startup fails, check `lastError` in `status` and the MCP `get_logs` tool.

Once connected, edit the UI and apply changes with MCP `reload` (or `await_reload` if `buildContinuous: true`).
