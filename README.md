# Aether

[![License: GPL-3.0-or-later](https://img.shields.io/badge/License-GPL--3.0--or--later-blue.svg)](LICENSE)
[![Kotlin Multiplatform](https://img.shields.io/badge/Kotlin-Multiplatform-blue.svg?logo=kotlin)](https://kotlinlang.org)

*Music for the mesh.*

Aether is a slow piece of generative music with a scene to match: a cloud of glowing points that turns in the dark. The piece is complete on its own. Connect it to your Meshtastic® node, and the packets heard on the air shape what plays.

Aether only listens. It sends nothing to the mesh and shows no charts or node lists. It's made to be left on.

It targets desktop, Android (phones, tablets, Android TV, and Google TV), iOS, and the web, and connects over Bluetooth, Network, or USB, or listens to a Meshtastic MQTT broker. Demo Mode plays without a node. On desktop, Aether can also play its notes to a MIDI output for a synth or DAW, and on desktop and Android it can paint the scene on a WLED light strip. On Android and in a WebXR browser, Spatial view puts the scene around you.

Meshtastic® is a registered trademark of Meshtastic LLC. Aether is a Meshtastic project.

## What this is

A Compose Multiplatform app on the [meshtastic-sdk](https://github.com/meshtastic/meshtastic-sdk), built with the [Kotlin Toolchain](https://kotlin-toolchain.org). It connects to a node over Network (TCP or WebSocket), Bluetooth, or USB, listens to a Meshtastic MQTT broker, or plays a scripted mesh in Demo Mode. The packets it hears shape a generative score and a slowly turning cloud of nodes, and the piece sounds complete with no traffic at all.

The score and the instruments are synthesized in pure Kotlin on every target, with a per-platform audio output. The app has no dashboard, charts or node lists on the scene.

## Screenshots

https://github.com/user-attachments/assets/744589c1-d363-423a-bf20-7f4a5e68d3e4

The 90 second demo above has sound; it was rendered offline from the in-repo simulated mesh with `./kotlin run -m tools -- video`. Below, stills from the same render, with 150 simulated nodes.

![The scene under a simulated mesh](docs/screenshots/scene-1.jpg)

![The scene a little later, with ripples from new packets](docs/screenshots/scene-2.jpg)

![The scene after the cloud has turned](docs/screenshots/scene-3.jpg)

The HUD in Demo Mode: the key, the connection, the node count, the genre and visual, the keyboard shortcuts, and the toolbar:

![The HUD with the status card and toolbar](docs/screenshots/hud.jpg)

The connect screen, with the settings cog at the top right, and Settings on a wide window, its topics beside the one open:

![The connect screen with its transports and the settings cog](docs/screenshots/connect.jpg)

![Settings with its topics beside the Speakers choice of stereo, 5.1 or 7.1](docs/screenshots/settings.jpg)

## Get Aether

- In a browser: [aether.meshtastic.org](https://aether.meshtastic.org) plays the latest release, and [aether-snapshot.meshtastic.org](https://aether-snapshot.meshtastic.org) the latest snapshot from `main`.
- Desktop and Android: download a build from [Releases](https://github.com/meshtastic/meshtastic-aether/releases). On Linux, the deb can [update through apt](docs/install.md#linux-updates-through-apt).
- Documentation: [meshtastic.github.io/meshtastic-aether](https://meshtastic.github.io/meshtastic-aether/), the same pages as [`docs/`](docs/). [Install Aether](docs/install.md) covers every target, Android TV, and running from source.

## Design and branding

The UI follows Material 3 Expressive with the standard motion scheme, on the standards' dark scheme. The app is dark-only by design: it is a calm projector and night piece. The type, color, wordmark, glyph, and voice are specified in [`docs/brand.md`](docs/brand.md). The app is called `Aether`, never `Meshtastic Aether`: `Meshtastic` names the network, the project and the mark, and the identifiers (`org.meshtastic.aether`, the `meshtastic-aether` repository and file names, the `MeshtasticAether` log folder and tag) keep the long form.

## Documentation

Using Aether:

- [Install Aether](docs/install.md): the web build, downloads, Android TV, and running from source.
- [Connect to a node](docs/connect.md): the transports, the saved connection, and the launch flags.
- [Controls](docs/controls.md): the HUD, the toolbar, the keys, Android's media controls, reduced motion, and kiosk mode for a public install.
- [Genres](docs/genres/README.md) and [Visuals](docs/visuals/README.md): each way Aether can sound and look, with a sample of each.
- [MIDI output](docs/midi.md): playing the notes to a synth or DAW from the desktop app.
- [WLED lights](docs/wled.md): painting the scene on a WLED light strip from the desktop or Android app.
- [Spatial view](docs/spatial.md): the scene around you on an Android phone, a headset, or a browser that supports WebXR.
- [Headless](docs/headless.md): playing with no window, to MIDI, the speakers, or an audio or video stream.
- [Troubleshooting](docs/troubleshooting.md): common problems and where the log is.
- [Updates and privacy](docs/privacy.md): what Aether keeps and when it checks for updates.

Reference and design:

- [`docs/design.md`](docs/design.md): goals, constraints, how the app works and what is built.
- [`docs/brand.md`](docs/brand.md): the brand spec and styleguide: voice, terminology, type, color, shape, and motion.
- [`docs/mesh-driven-parameters.md`](docs/mesh-driven-parameters.md): the parameter reference, for contributors.
- [`docs/prior-art.md`](docs/prior-art.md): the survey of prior work and licenses behind the design.
- [`docs/tools.md`](docs/tools.md): the offline render, analysis, video and MIDI export tools.
- [`docs/visuals.md`](docs/visuals.md): how to write a new visual from the template.
- [`docs/verified-on.md`](docs/verified-on.md): what has been built, tested and run on each target.
- [`docs/architecture.md`](docs/architecture.md): the modules, hosts and launch flags.
- [`AGENTS.md`](AGENTS.md): rules for coding agents.
- [`RELEASING.md`](RELEASING.md): versions, snapshots, the release workflow and how updates work.
- [`SECURITY.md`](SECURITY.md): how to report a vulnerability, and what is in scope.
- [`CHANGELOG.md`](CHANGELOG.md): what changed in each release.
- [`CONTRIBUTING.md`](CONTRIBUTING.md): build, test and submit a change.

## Credits

The app is inspired by *Sonorous Reception* (190 South LaSalle, Chicago, 2022), a lobby sound sculpture by iart with sound design by Idee und Klang, whose generative score follows the hour, the weekday and the weather. [`NOTICE`](NOTICE) lists the ported code and its licenses.

## Contributing

Sign every commit with the Developer Certificate of Origin (DCO):

```shell
git commit -s -m "Your message"
```

[`CONTRIBUTING.md`](CONTRIBUTING.md) has the full flow.

## License

GPL-3.0-or-later. See [`LICENSE`](LICENSE).

## Related Meshtastic projects

- [meshtastic.org](https://meshtastic.org): the project site and documentation.
- [`meshtastic/meshtastic-sdk`](https://github.com/meshtastic/meshtastic-sdk): the Kotlin Multiplatform SDK this app links to a node with.
- [`meshtastic/Meshtastic-Android`](https://github.com/meshtastic/Meshtastic-Android) and [`meshtastic/Meshtastic-Apple`](https://github.com/meshtastic/Meshtastic-Apple): the Android and Apple clients.
- [Design standards](https://github.com/meshtastic/design/tree/master/standards): the standards the clients implement.
