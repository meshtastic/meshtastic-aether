- `--kiosk` (the `kiosk` extra on Android and Android TV) locks a public install: the HUD has no Settings or
  Disconnect, the D key does nothing, and Back only closes the HUD.
- A headless run, or a desktop kiosk, exits with status 3 when its audio output takes nothing for 10 s, so systemd or
  a launcher restarts it.
