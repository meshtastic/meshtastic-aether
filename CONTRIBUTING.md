# Contributing to Aether

This guide covers setting up a build, running the checks and submitting a change.

## Code of conduct

The project follows the [Meshtastic Code of Conduct](https://meshtastic.org/docs/legal/conduct/).

## Developer Certificate of Origin (DCO)

Meshtastic uses the [Developer Certificate of Origin](https://developercertificate.org/), not a CLA. Signing off certifies that you wrote the patch, or may submit it, under the project's license (GPL-3.0-or-later).

Sign every commit with `-s` (`--signoff`):

```shell
git commit -s -m "Your message"
```

That appends a trailer:

```text
Signed-off-by: Your Name <your.email@example.com>
```

To sign off by default:

```shell
git config --global user.name "Your Name"
git config --global user.email "your.email@example.com"
git config --global format.signOff true
```

To sign off existing commits, where `N` is the number of commits to amend:

```shell
git rebase --signoff HEAD~N
git push --force-with-lease
```

## Environment

| Tool | Version |
|---|---|
| Kotlin Toolchain | pinned by the `./kotlin` wrapper (`kotlin.bat` on Windows), which downloads the toolchain and its JRE on first use; no separate install |
| Kotlin, Compose Multiplatform | pinned in `common.module-template.yaml` |
| Dependency versions | `libs.versions.toml`; Material3 is pinned to the line that pairs with Compose because the Expressive APIs are public only from 1.12, so bump it together with Compose |
| Android SDK | only to build or run `androidApp`, with `ANDROID_HOME` set |
| Xcode | on macOS, only for `iosApp` and the iOS targets |
| Browser | only to run `webApp`; a gesture starts the audio |

The Kotlin Toolchain is in alpha, so commands can change between versions. `./kotlin --help` lists them.

Clone:

```shell
git clone https://github.com/meshtastic/meshtastic-aether.git
cd meshtastic-aether
```

## Build and test

| Task | Command |
|---|---|
| Build every target that compiles on this OS | `./kotlin build` |
| Full check (the tests and detekt) | `./kotlin check` |
| Lint only, ktlint's formatting rules included; a finding is fixed in code, never baselined | `./kotlin check detekt` |
| Apply ktlint's formatting fixes | `./kotlin do detektFormat` |
| Engine, genre, visual and shared tests on the JVM | `./kotlin test -m engine -m genre-ambient -m genre-dub -m genre-trance -m genre-house -m genre-lofi -m genre-holiday -m genre-fireplace -m visual-api -m visual-ambient -m visual-constellation -m visual-template -m visual-holiday -m visual-fireplace -m visual-strands -m visual-contour -m shared -p jvm` |
| The same tests on Wasm, when any of those modules changed (check the output for `ERROR` lines) | `./kotlin test -m engine -m genre-ambient -m genre-dub -m genre-trance -m genre-house -m genre-lofi -m genre-holiday -m genre-fireplace -m visual-api -m visual-ambient -m visual-constellation -m visual-template -m visual-holiday -m visual-fireplace -m visual-strands -m visual-contour -m shared -p wasmJs` |
| Tools tests | `./kotlin test -m tools -p jvm` |
| `BuildInfo` generator tests | `./kotlin test -m build-info` |
| JVM line coverage of engine, the genre and visual modules, shared and tools (the JVM tests of all of them run under it; report in `build/coverage/html`; CI fails under 85%) | `scripts/coverage.sh` |
| Build the iOS app (macOS) | `./kotlin build -m iosApp` |
| Run the desktop app | `./kotlin run -m desktopApp` |
| Run the web app | `./kotlin run -m webApp` |
| Render the simulated mesh to a WAV file | `./kotlin run -m tools -- sparse 1 /tmp/sparse.wav` |
| Render a demo video offline (needs ffmpeg) | `./kotlin run -m tools -- video 90 /tmp/demo.mp4` |
| Export the simulated mesh as a MIDI file | `./kotlin run -m tools -- midi 3600 /tmp/mesh.mid` |
| List the modules | `./kotlin show modules` |

[`docs/install.md`](docs/install.md) lists the other run targets, and [`docs/connect.md`](docs/connect.md) the connection flags.

## CI and dependency updates

`.github/workflows/ci.yml` runs the same gate as above in three parts:

- Linux: build every module, the JVM tests under coverage, engine, genre, visual and shared tests on Android and Wasm, the `BuildInfo` generator tests, the vendored-plugin check, detekt and the Kotlin/Native test-name check.
- A lint job: the changelog fragment check, actionlint and shellcheck.
- macOS: the engine, genre, visual and shared tests on the iOS simulator plus the iOS app build, where `scripts/ios-ci-scope.sh` decides whether the iOS shards run.

The `./kotlin` wrapper provisions the toolchain and its JDK, and CI caches both under `~/kotlin-cache`. CI also restores each job's `build/` from main, so unchanged modules are not recompiled; only main saves these caches, and `prune-caches.yml` deletes the entries a newer save supersedes.

Renovate follows `.github/renovate.json`, which extends the org's `kmp-library` policy. Non-major updates automerge once the required CI checks pass. The preset reads Kotlin in `common.module-template.yaml` and holds it for a person, who checks the meshtastic-sdk's compiler first; a local regex manager reads Compose there. `./kotlin update` updates the toolchain itself, rewriting the wrapper's version and checksum together. `.github/workflows/toolchain-update.yml` runs it nightly and opens a pull request for a person to merge. `.github/workflows/toolchain-plugins-update.yml` does the same nightly for the vendored `plugins/detekt` when `meshtastic/kmp-toolchain` has a newer tag.

## Changelog

[`CHANGELOG.md`](CHANGELOG.md) is hand-written in [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) form, and no entry is generated from commits. Add a fragment to [`changelog.d/`](changelog.d/README.md), never `CHANGELOG.md` itself, for anything a listener or operator would notice: a new or changed behavior, a flag, a transport, a fix to something they could hit. Refactors, test-only changes and CI changes get no entry. The release cut folds the fragments in; [`RELEASING.md`](RELEASING.md) has the steps.

## Architecture rules

[`AGENTS.md`](AGENTS.md) holds the rules and the reasons: the dependency limit, the pure-Kotlin common source set, time as the audio sample counter, an allocation-free render loop, the contract files that change only on purpose, and the test rules. If a rule is in your way, open an issue to discuss the design; don't work around it.

## Submitting a change

1. Fork and branch off `main`, with a short descriptive branch name (`fix/reconnect-countdown`).
2. For non-trivial work, open an issue or comment on an existing one before investing days in it.
3. Make the change:
   - Add tests where there is behavior to verify. A test names the regression it catches, and its expected values come from music theory, the design documents, the proto or the design standards, never from running the code under test.
   - Update `docs/` and `README.md` if the change touches behavior, flags or design.
   - Run `./kotlin check`, plus `./kotlin test -m engine -m genre-ambient -m genre-dub -m genre-trance -m genre-house -m genre-lofi -m genre-holiday -m genre-fireplace -m visual-api -m visual-ambient -m visual-constellation -m visual-template -m visual-holiday -m visual-fireplace -m visual-strands -m visual-contour -m shared -p wasmJs` when engine, genre, visual or shared code changed, and fix anything red.
4. Sign off every commit (`git commit -s`).
5. Open the PR and fill in the template.
6. Iterate on review. PRs are squash-merged, so intermediate commits don't need to be tidy, but each PR lands as one coherent commit.

### Commit messages

Use Conventional Commits:

```text
feat(ui): add a cancelable reconnect countdown
fix(mesh): treat hop_start 0 as unknown distance
docs(readme): list the launch flags
```

The squash-merge subject is what ships, so keep it readable.

## Adding a visual

A new look for the scene is a `visual-<name>` module on `visual-api` alone, registered in `shared/src/Visuals.kt`, the
same path a genre takes. `scripts/new-visual.sh <id> <Name>` starts one from the template, and
[`docs/visuals.md`](docs/visuals.md) has the contract, the rules every visual follows and the brand rules. A new visual
starts as a draft that only `--visual <id>` reaches, and its PR carries the clip and stills from
`scripts/visual-clips.sh <id>`.

## Icons and branding

Edit `branding/*.svg`, run `scripts/icons.sh` and commit the regenerated outputs. The script needs `rsvg-convert` (or Nix, which it falls back to) and ImageMagick (`magick`) with the DejaVu Sans Bold font for the Android TV banner. Never alter or recolor the Meshtastic M mark, and use only palette colors from the design standards.

## Reusing code from other projects

Aether is GPL-3.0-or-later, so ported code must be MIT, BSD, Apache-2.0, public domain or another GPL-compatible license. Keep the original copyright and license notice, and add the source and the files it became to [`NOTICE`](NOTICE). Never port Shadertoy code, Faust `vital_rev` or `kb_rom_rev1`. Code from Meshtastic projects under GPL-3.0 can be reused with the origin noted in the commit message.

## Reporting bugs and security issues

Open an issue from the bug template. It asks for the app version, the platform (desktop, Android, Android TV or Google TV, Android XR, iOS or web), the transport (Network, which covers TCP and WebSocket, Bluetooth, USB, MQTT or Demo Mode) and the node's firmware version. Attach the relevant lines of the log; [`docs/troubleshooting.md`](docs/troubleshooting.md#logs) says where it is.

Don't open a public issue for a security problem. File a private GitHub Security Advisory as [`SECURITY.md`](SECURITY.md) describes.

## Questions

General Meshtastic questions belong in the [community channels](https://meshtastic.org/docs/community/).
