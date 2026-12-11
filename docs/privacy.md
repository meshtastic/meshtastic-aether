# Updates and privacy

Aether only listens: it sends nothing to the mesh and publishes nothing to an MQTT broker.

- On the device it keeps the saved connection, the last transport, the volume, mute, headphone mode, brightness, speaker layout, genre, chosen visual, pane opacity, MIDI choices and lights, and writes a local log.
- MIDI goes only to an output on the same computer.
- With [WLED lights](wled.md) set, the strip's colors, and nothing else, go to the controller you name.
- A headless run with `--stream` serves the music, and with `--video` the scene, and nothing else, to whoever connects to its port. `--video-to` sends the same to the server you name.
- On Android the Spatial view's AR mode uses the camera only while it is open, through Google Play Services for AR (ARCore), which Google provides under the Google Privacy Policy.
- Android and desktop builds from [Releases](https://github.com/meshtastic/meshtastic-aether/releases) check this repository's releases for a newer build shortly after launch and then daily, and download one only when asked. A release build follows releases. A snapshot build, a separate app called Aether Snapshot with its own settings, follows snapshots. Tapping the version under Settings > About (the cog on the connect screen) checks on demand.
- Store installs, iOS, the web build and local builds never check.
