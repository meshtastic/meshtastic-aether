# Security policy

## Reporting a vulnerability

Do not open a public GitHub issue. File a private [GitHub Security Advisory](https://github.com/meshtastic/meshtastic-aether/security/advisories/new) on this repository.

Maintainers aim to acknowledge a report within five business days and to ship a fix or mitigation within 90 days, depending on severity. The advisory credits the reporter unless they prefer to stay anonymous.

## Supported versions

Aether is pre-1.0. Only the latest published release receives security fixes, and there is no long-term support branch. A support window will be published here with 1.0.

## Scope

The app only listens. It connects to a node over Network (TCP or WebSocket), Bluetooth or USB, or listens to a Meshtastic MQTT broker, stores a saved connection, the last transport, the volume and mute, the headphone mode, the brightness, the speaker layout, the genre, the chosen visual, the pane opacity, the MIDI choices and the lights on the device, writes a local log, and sends nothing to the mesh. A headless run with `--stream` serves audio, and with `--video` video, over HTTP on the port the user chose, and `--video-to` pushes the video to the URL the user gave, and `--wled` or Settings > Lights sends the strip's pixels as DDP over UDP to the WLED controller the user named. Android and desktop builds from CI also read their own channel's newest release from GitHub's releases API, and the `update-notes.tsv` of a newer build, and download the build it names only when asked. The security surface is the data it accepts from a node or broker, deep links, the headless audio and video stream, what it keeps locally and the update.

An update is trusted as far as HTTPS and this repository's releases are: GitHub records each file's SHA-256 when it is uploaded and the API returns it, and the file must match it. Files are only downloaded from this repository's release URLs. On Android the package must also carry the installed app's signing key and a higher version code. The desktop jar is not signed, so its digest guards against a damaged download, not against a replaced release. `AETHER_UPDATE_RELEASE` points the check at another release object for testing, and whoever sets it chooses what is installed.

In scope:

- Handling of hostile or malformed data from a node or broker connection: packets, node information and telemetry that crash the app, exhaust memory or stall the audio.
- The saved connection and the local log: contents that should not be stored, or that leave the device.
- Any network traffic other than the connection to the node or broker the user chose, a headless stream or video push, the DDP packets to a WLED controller the user named, and the update check.
- The update: release and `update-notes.tsv` parsing, download verification and the install.
- Build infrastructure and dependency sources.

Out of scope, so report to the upstream owner:

- The Meshtastic firmware ([`meshtastic/firmware`](https://github.com/meshtastic/firmware)).
- The [`meshtastic/meshtastic-sdk`](https://github.com/meshtastic/meshtastic-sdk) library, which carries the transports, framing and handshake.
- Third-party libraries and ported code listed in [`NOTICE`](NOTICE).

## Disclosure

After a fix ships, the advisory is published, with a CVE ID where one applies. Disclosure is coordinated with the reporter on a timeline.
