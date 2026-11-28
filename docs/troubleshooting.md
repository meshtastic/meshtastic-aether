# Troubleshooting

- Headless over ssh: the desktop app needs a display, so use the render tool to produce a WAV file instead.
- Bluetooth permission: Android asks for Bluetooth scan and connect permission on the first scan, and without it the scan does not start and the log says so. macOS and Linux need Bluetooth enabled and permitted for the terminal or app.
- Local network permission: Android 17 asks for Nearby devices before the first Network connection, since the system blocks sockets to the local network without it. Without it the connection doesn't open and the status line says what to allow; granting Bluetooth also grants it.
- Silent on web: browsers block audio until a gesture, so tap the start screen.
- No Bluetooth on web: the type is listed only where the browser has Web Bluetooth (Chrome and Edge, not Firefox or Safari; Chrome on Linux has it off by default), and the page must be served over HTTPS or from `localhost`.
- No sound on desktop: check M (mute) and the volume in the HUD.

## Logs

Desktop writes `aether.log` (and stdout) to `$XDG_STATE_HOME/meshtastic-aether/` or `~/.local/state/meshtastic-aether/` on Linux and `~/Library/Logs/MeshtasticAether/` on macOS, and keeps one older generation as `aether.log.1`. Android logs to logcat under `MeshtasticAether`, and web logs to the browser console.

The log records the session's connection, connection state changes, Bluetooth scan results, failures, and key and mode changes. A `coverage` line follows ten minutes after the connection comes up and then hourly: the distinct nodes reporting each telemetry field, the role and hardware mix, and whether the connected node reports LocalStats. One line a minute records packets heard by kind, notes scheduled, connection state, key, mode, section and volume.
