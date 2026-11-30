# Troubleshooting

- Headless over ssh: add `--headless` on desktop (see [Headless](headless.md)) to play to MIDI, the speakers, or a network audio stream without a display, or use the render tool to produce a WAV file.
- Bluetooth permission: Android asks for Bluetooth scan and connect permission on the first scan, and without it the scan does not start and the log says so. macOS and Linux need Bluetooth enabled and permitted for the terminal or app.
- Local network permission: Android 17 asks for Nearby devices before the first Network connection, since the system blocks sockets to the local network without it. Without it the connection doesn't open and the status line says what to allow; granting Bluetooth also grants it.
- Silent on web: browsers block audio until a gesture, so tap the start screen.
- No Bluetooth on web: the type is listed only where the browser has Web Bluetooth (Chrome and Edge, not Firefox or Safari; Chrome on Linux has it off by default), and the page must be served over HTTPS or from `localhost`.
- No sound on desktop: check M (mute) and the volume in the HUD.
- MQTT drops when another device joins: a phone and a TV on the same public broker have been seen disconnecting each other, and the cause is not known yet. The log names each connection's MQTT client id when it connects and the broker's reason when it drops, so include those lines when you report it.

## Logs

Desktop writes `aether.log` (and stdout) to `$XDG_STATE_HOME/meshtastic-aether/` or `~/.local/state/meshtastic-aether/` on Linux and `~/Library/Logs/MeshtasticAether/` on macOS, and keeps one older generation as `aether.log.1`. Android logs to logcat under `MeshtasticAether`, and web logs to the browser console.

The log records the session's connection, connection state changes, Bluetooth scan results, failures, and key and mode changes. A `coverage` line follows ten minutes after the connection comes up and then hourly: the distinct nodes reporting each telemetry field, the role and hardware mix, and whether the connected node reports LocalStats. One line a minute records packets heard by kind, notes scheduled, connection state, key, mode, section and volume.

## Snapshot diagnostics

Snapshot builds (Aether Snapshot) and local builds (Aether Dev) log at debug level: on top of the lines above, one line per packet heard (kind, the sender's `!xxxxxxxx` id, hops, SNR, RSSI and MQTT) and per node seen (role, hardware, and whether it has a name and a position, never the name or position themselves), plus the update check's URL and files. A release logs at info level and has none of the below. `--log-level debug|info|warn|error` sets the level on any build, on desktop and in a headless run, and Android takes it as an intent extra (`--es log_level debug`).

Settings > About in a snapshot has **Share log** on Android, which sends the newest 2,000 lines to any app that takes text, and **Open log folder** on desktop.

On Android, adb reaches a snapshot through broadcasts that only the shell can send. Name the snapshot's package, or `org.meshtastic.aether.dev` for a local build (Aether Dev), which installs beside the snapshot:

```sh
adb shell am broadcast -p org.meshtastic.aether.snapshot -a org.meshtastic.aether.debug.DUMP          # build, update check, session, link, music and every parameter
adb shell am broadcast -p org.meshtastic.aether.snapshot -a org.meshtastic.aether.debug.CHECK_UPDATE  # check for an update now
adb shell am broadcast -p org.meshtastic.aether.snapshot -a org.meshtastic.aether.debug.LOG_LEVEL --es level info
adb shell am broadcast -p org.meshtastic.aether.snapshot -a org.meshtastic.aether.debug.PASSES --es off halos,background  # skip scene passes to time each one; --es off "" draws all again
adb logcat -s MeshtasticAether
```

A transport is picked the same way as at launch, with `am start -n org.meshtastic.aether.snapshot/org.meshtastic.aether.MainActivity --es tcp host:port` (or `--ez demo true`, or `--ez mqtt true` for the public MQTT broker). A snapshot stays an optimized, non-debuggable build, since a debuggable one runs several times slower on a TV.
