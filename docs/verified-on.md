# Verified on

What has run on real hardware. "Not run" means nobody has tried it on a device, not that it is known to fail.

[0.1.0](https://github.com/meshtastic/meshtastic-aether/releases/tag/v0.1.0) (build 170, released 30 November 2026) and [0.2.0](https://github.com/meshtastic/meshtastic-aether/releases/tag/v0.2.0) (build 193, released 1 December 2026) were built and tested by the release workflow: the web build, the Android APK and AAB, and the Linux, Windows and macOS desktop installers all built; the engine, genre, visual and shared tests passed on the JVM, on Wasm and on the iOS simulator; and the web build was deployed to [aether.meshtastic.org](https://aether.meshtastic.org), where the workflow checked that it serves. The device runs below come from the snapshot builds of November and December 2026 that led up to them, not from the release builds themselves.

## Targets

| Target | Built | Tests | Run |
| --- | --- | --- | --- |
| jvm (Linux) | yes | engine, genre, shared, tools and Compose UI tests pass | offline renders only |
| jvm (macOS, M4) | yes | - | 6 h live run against a real mesh (about 210 nodes): 59.9 fps, p95 18 ms, 340 MB, about 27% of one core, LocalStats delivered, no warnings. On JetBrains Runtime the visible window holds 60 fps. MQTT on the public broker connects in 2 s with the shared login and decrypts default-key channels |
| wasmJs | yes | shared tests pass in the browser runner | Chrome on Linux: the connect screen, and the Bluetooth chooser path against a stubbed `navigator.bluetooth`; never against a node |
| Android phone (Pixel 9 Pro) | release and snapshot builds | - | Live MQTT on the public broker: renders at the panel's 120 Hz with up to about 2,000 nodes; earlier builds held 60 fps past 1,600 nodes with frame p50 8 to 10 ms and no jank. Packets keep flowing once the node window is full. Live TCP to a node, Demo Mode, phone AR and self-update also run (below) |
| Android phone (Pixel, Android 10) | snapshot build | - | Background playback's notification buttons (below) |
| Android TV (Chromecast with Google TV, Android 14) | release and snapshot builds | - | Live MQTT on the public broker: 56 to 59 fps with up to about 1,080 nodes (frame p50 40 ms, p95 57 ms, under 5% janky). Demo Mode with about 340 orbs: 59.5 to 59.9 fps with no slow frames on current builds, up from 45 fps before the frame-time work, and the node allowance grows to about 390. HUD, remote keys, Back, and the connect screen opening with no tooltip or focus until the first D-pad press checked. Audio thread under half a core, no underruns. On 1 December 2026 a build from `main` held about 45 fps on live MQTT, with or without the snapshot app running beside it; the cause is not known |
| iOS | shared compiles for the simulator; iOS app built in CI | iOS simulator tests pass | never run on an iPhone or iPad: no iOS device is at hand, so iOS stays simulator-only |
| Android XR headset | compiles | - | never run |

## Features

| Feature | Device | Result |
| --- | --- | --- |
| MQTT, `--ez mqtt true` launch extra | TV, 9 Pro | Pass: connects at once, packets every minute, the window turns over after two idle minutes |
| Per-sender rate limit | TV, 9 Pro | Pass: a handful of packets limited each minute on the public broker |
| Node allowance from the frame rate | TV, 9 Pro | Pass: grows past 1,000 nodes on both while frames keep up |
| Self-update, Android | 9 Pro | Pass, twice, from the Install button; Play Protect asks for a fingerprint to install without scanning |
| Self-update, desktop | Linux, Mac | Found, downloaded, verified and restarted on Linux against a local manifest; pressing Install in a desktop window has not been run |
| Background playback | 9 Pro, Android 10 Pixel | Pass: keeps playing with a live connection after a swipe from recents, pauses for an alarm and resumes, media keys and the notification's Pause, Play and Stop work. A phone call and a headphone unplug were reported fine, but the log never showed either |
| Phone AR: open, track, find the floor, Home and back, 180° turn, ripples and haze | 9 Pro | Pass |
| Phone AR with Contour (`--visual contour`) | 9 Pro | Pass: tracked a lit room, drew the contour lines and stems on the floor at about 59 fps (p95 13 ms), no crash |
| Phone AR: Play Services for AR install prompt, a phone without ARCore | - | Not run: every phone at hand has ARCore |
| Web AR, Android XR headset | - | Not run: no headset |
| Surround from Settings > Speakers | TV | Falls back to stereo as designed, since the TV's output reports two channels; never heard on a 5.1 or 7.1 system |
| Surround on iPhone, AirPods spatial audio, Android spatial audio, the browser | - | Not run |
| TalkBack | 9 Pro | Every HUD control is labeled in the accessibility tree; nobody has listened with TalkBack on, and the 0.2.0 pass left it out |
| Keeping nodes through reconnects | 9 Pro | Pass: six reconnects across a Wi-Fi drop on MQTT dropped no orbs, nodes kept climbing from 743 to 2,032, and frames held 120 fps |
| A TV and a phone on the public broker at once | TV, 9 Pro | The drops were never the two devices: the broker sends MQTT topic aliases the client never allowed (`TOPIC_ALIAS_INVALID`, 0x94), and each device dropped on its own about every 1.3 minutes, 18 drops in 13 minutes, each back in about 2.5 s. A build that accepts topic aliases ran 13 minutes on both with no drops, the phone at 119 to 120 fps past 1,700 nodes |
| Bluetooth | - | Not exercised on a live node |
| USB serial | - | Port labels tested; not exercised on a live node |
| MIDI output | - | Covered by tests; not run with a hardware synth |
| Headless and `--stream` | - | Covered by tests. The 0.2.1 snapshot jar played `--headless --demo --stream` and `--wled` in a Debian 13 arm64 container on Apple silicon with Debian's Java 25, loading no Skia classes; not run on a Raspberry Pi |
| Headless `--video` | - | 540p and 720p at 30 fps on 4 x86 cloud cores; not run on a Raspberry Pi, `--video-to` not run against a media server |
| Genres (Dub, Trance, Melodic House, Lo-Fi) and the genre picker | - | An hour of each genre rendered offline at a silent, a sparse and a busy mesh for the 0.2.0 listening pass, which graduated all four; not heard on a device |
| Holiday and Fireplace genres and visuals | - | Covered by tests, including the loudness target; not run on a device |
| Kiosk mode and the audio output watchdog | - | Covered by tests; not run on a device or left running as an install |
| Reduced motion from the system setting | - | Covered by tests; not run with the setting on a device |
| Debug Panel pins and `--tune` | - | Covered by tests and offline renders; not judged by ear on a device |
| Linux AppImage | - | Built locally from a 0.2.1 jar on Ubuntu 26.04 (x86_64): it starts the window and the demo session under Xvfb (software rendering, no GL), runs `--headless --demo --stream`, and the snapshot one carries its own name. `zsync` rebuilt one snapshot AppImage from an older one over local HTTP, matching its SHA-1. Not run on a desktop with a GPU, on another distribution or from CI, and AppImageUpdate not run against a GitHub release |
| Linux arm64 deb | - | Built in an arm64 Ubuntu 24.04 container on Apple silicon with the build job's steps, signed into an amd64 and arm64 apt repository with a test key, and installed from it with apt in a Debian 13 arm64 container with no desktop: `--headless --demo --stream` played and `apt remove` succeeded. Not built on CI's arm64 runner or run on a Raspberry Pi |
| apt repository | - | The snapshot repository's signature and package list check out with apt (`aether-snapshot` 0.1.0+179); not installed or upgraded on a desktop. 0.1.0 shipped before it; 0.2.0 is the first release with the signed apt repository |

The live runs were watched through the log and frame statistics; nobody sat through them to judge the sound or the visuals. The real mesh sent no pressure or wind reports (6 nodes with temperature, 20 with battery), so those paths are proven only by tests and the demo. Android did not resolve a node's `.local` name in testing, so on Android connect by IP address.
