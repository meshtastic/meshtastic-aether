# Install Aether

Aether runs on desktop (Linux, macOS, and Windows), Android (phones, tablets, Android TV, and Google TV), iOS, and the web.

## In a browser

Each release's web build is served at [aether.meshtastic.org](https://aether.meshtastic.org), and the latest snapshot's at [aether-snapshot.meshtastic.org](https://aether-snapshot.meshtastic.org). Browsers block audio until a gesture, so tap the start screen. Bluetooth needs a browser with Web Bluetooth (Chrome or Edge); a WebSocket address on the Network pane works everywhere.

## Download

[Releases](https://github.com/meshtastic/meshtastic-aether/releases) carry:

- The Android APK and AAB.
- Desktop installers, each with its own runtime: a `.deb` for Linux x64, a `.dmg` for Apple silicon macOS and an `.msi` for Windows x64. The macOS app is ad hoc signed, not notarized: try to open it, then allow it under System Settings > Privacy & Security > Open Anyway.
- The desktop jar for Linux and macOS, which runs with Java 25: `java -jar aether-X.Y.Z-desktop-linux-x64.jar`.
- A zipped web build to serve from any static host.

The `snapshot` prerelease carries the same files built from the latest `main` that passed CI, plus what the next release adds: an `.AppImage` for Linux x64 and a `.deb` and `.AppImage` for Linux arm64. Its web build is served at [aether-snapshot.meshtastic.org](https://aether-snapshot.meshtastic.org).

## Linux updates through apt

Each release from 0.2.0 on, and the `snapshot` prerelease, is a signed apt repository, so `apt upgrade` (or Software Updater) installs each new build. It serves amd64 and, from the first release after 0.2.1, arm64 (a 64-bit Raspberry Pi OS); until then only the `snapshot` repository has arm64. Add it once, after or instead of installing the downloaded deb:

```sh
# a release ("aether")
sudo curl -fsSLo /usr/share/keyrings/aether-archive-keyring.gpg https://github.com/meshtastic/meshtastic-aether/releases/latest/download/aether-archive-keyring.gpg
echo "deb [arch=$(dpkg --print-architecture) signed-by=/usr/share/keyrings/aether-archive-keyring.gpg] https://github.com/meshtastic/meshtastic-aether/releases/latest/download/ ./" | sudo tee /etc/apt/sources.list.d/aether.list
sudo apt update && sudo apt install aether

# a snapshot ("aether-snapshot"), which installs beside a release
sudo curl -fsSLo /usr/share/keyrings/aether-archive-keyring.gpg https://github.com/meshtastic/meshtastic-aether/releases/download/snapshot/aether-archive-keyring.gpg
echo "deb [arch=$(dpkg --print-architecture) signed-by=/usr/share/keyrings/aether-archive-keyring.gpg] https://github.com/meshtastic/meshtastic-aether/releases/download/snapshot/ ./" | sudo tee /etc/apt/sources.list.d/aether-snapshot.list
sudo apt update && sudo apt install aether-snapshot
```

The app's own update check only points a deb install at the release page, since apt owns the installed files.

## Linux AppImage

The `.AppImage` (on the `snapshot` prerelease until the next release) is the same app as the deb in one file that runs without installing: `chmod +x aether-X.Y.Z-desktop-linux-x64.AppImage` (`linux-arm64` on arm64), then run it. It mounts itself with `fusermount`, which most desktops have (`sudo apt install fuse3` otherwise); without FUSE, run it with `--appimage-extract-and-run`. [AppImageUpdate](https://github.com/AppImageCommunity/AppImageUpdate), or an AppImage manager such as Gear Lever, updates it from its own channel's release (a snapshot from the `snapshot` prerelease), downloading only what changed; the app's own update check points it at the release page.

## Android TV and Google TV

The Android app installs on Android TV and Google TV with a launcher banner. Use a release build on a TV device: `./kotlin run -m androidApp -v release` (a debug build is debuggable and runs far slower on a weak CPU). A build from source is its own app, "Aether Dev" (`org.meshtastic.aether.dev`), so it installs beside a release or a snapshot instead of replacing it. Typing a host with a remote is slow, so start it over `adb` with the desktop flags as intent extras:

```sh
# a build from source; a release is org.meshtastic.aether, a snapshot org.meshtastic.aether.snapshot
adb shell am start -n org.meshtastic.aether.dev/org.meshtastic.aether.MainActivity --es tcp 192.168.1.20:4403
# also: --es serial <port>, --ez demo true, --ez replay true, --ez mqtt true (or --es mqtt <broker>, --es mqtt_topic <root>),
#       --es brightness 40, --es wled <host[:port]>, --es wled_leds N, --ez ask true, --es genre ambient|dub|trance|house|lofi|holiday|fireplace, --es visual ambient|constellation|contour|strands|holiday|fireplace, --es channels 5.1, --es tune turn-time=900,
#       --ez kiosk true, --es log_level debug
```

After the first connect the saved connection reconnects on its own. tvOS is not possible: Compose Multiplatform and meshtastic-sdk publish no tvOS variants. On an Apple TV, mirror the iOS app with AirPlay.

## Run from source

```sh
./kotlin run -m desktopApp                      # desktop
./kotlin run -m desktopApp -- --fullscreen      # also: --demo, --replay, --tcp host[:port], --serial PORT, --mqtt [BROKER], --mqtt-topic ROOT, --ask, --kiosk, --brightness 0-100, --midi NAME, --midi-list, --genre ambient|dub|trance|house|lofi|holiday|fireplace, --genre-list, --visual ambient|constellation|contour|strands|holiday|fireplace, --visual-list, --channels 2.0|5.1|7.1, --tune key=value[,key=value], --wled host[:port], --wled-leds N, --log-level debug|info|warn|error
./kotlin run -m desktopApp -- --headless --demo --midi NAME   # no window: MIDI, the speakers, --stream [PORT] or --video; see headless.md
./kotlin run -m webApp                          # browser; tap to start audio
./kotlin run -m androidApp                      # device or emulator
./kotlin run -m iosApp                          # Mac only
./kotlin test -m engine -m genre-ambient -m genre-dub -m genre-trance -m genre-house -m genre-lofi -m genre-holiday -m genre-fireplace -m visual-api -m visual-ambient -m visual-constellation -m visual-template -m visual-holiday -m visual-fireplace -m visual-strands -m visual-contour -m shared -p jvm   # engine, genre, visual and shared tests (wasmJs: -p wasmJs)
```

The `./kotlin` wrapper downloads the Kotlin Toolchain on first use. [`CONTRIBUTING.md`](../CONTRIBUTING.md) lists the build and test commands, and [Connect to a node](connect.md) covers the connection flags.

To record the sound for a video, start the desktop app with `AETHER_RECORD_AUDIO=out.wav`. The file is 16-bit stereo and stays playable if the app is killed.
