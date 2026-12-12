# Offline tools

```sh
./kotlin run -m tools -- sparse 1 /tmp/sparse.wav   # silent | sparse | busy, hours, output [seed] [--at <UTC instant>] [--genre <id>] [--channels 2.0|5.1|7.1] [--tune key=value]
./kotlin run -m tools -- analyze /tmp/sparse.wav    # per-window peak, RMS, clipping, centroid, LUFS, low band, pulse, rests
./kotlin run -m tools -- video 90 /tmp/demo.mp4     # the app's engine and scene rendered offline to H.264 and AAC (needs ffmpeg; --nodes, --speed, --seed, --at, --warmup, --fps, --size WxH, --brightness 0-100, --genre <id>, --visual <id>, --view flat|spatial, --tune key=value)
./kotlin run -m tools -- midi 3600 /tmp/mesh.mid    # the composer's notes as a Standard MIDI File (MPE; --range 2, --layout two, --nodes, --speed, --seed, --at, --allowance, --genre <id>, --tune key=value)
./kotlin run -m tools -- ddp --port 4048 --leds 144 [--layout strip|ring|matrix WxH]   # a stand-in for a WLED: draws the DDP Aether sends (--record out.mp4, --png out.png, --seconds, --wait; no flag opens a window)
./kotlin run -m blescan -- 15                       # scan for nodes for 15 s, print what is found
```

The render tool runs the simulated mesh through the composer and synth offline. Real captures stay local (`captures/` is ignored).

## ddp

`ddp` is a WLED stand-in for testing [the lights](wled.md) without a controller. It listens for DDP on a UDP port, reassembles each frame by data offset and shows it on the push flag, as WLED does, and draws every LED as a soft dot in a strip, a ring or a matrix (`--layout matrix 16x8`, rows left to right). With `--record` or `--png` it runs headless: it starts at the first frame, stops `--seconds` later (10 by default), writes the video through ffmpeg (30 pictures a second of real time, a picture repeated if drawing lags) and the last frame as a PNG, and prints frames a second and packets a frame; it gives up when no frame comes within `--wait` seconds (60, headless runs only). With neither flag, it opens a small window that never takes focus, so a fullscreen app keeps the keyboard, and `--seconds` closes the window after that long.

```sh
./kotlin run -m tools -- ddp --port 4048 --leds 144 --png /tmp/strip.png --seconds 30
./kotlin run -m desktopApp -- --headless --demo --stream --wled 127.0.0.1:4048 --wled-leds 144
```

## Loudness

Every genre's offline render meets one target, and `tools/test/tools/LoudnessTargetTest.kt` holds it: on a busy mesh, -16 LUFS integrated (BS.1770, within 2 LU; AES TD1008's level for music streams), on a sparse mesh between -24 and -16 LUFS (a groove genre keeps its beat on a quiet mesh, so it sits closer to its busy level than ambient does), and true peak at or below -1 dBTP on both. The synth's master gain sets the level ahead of the shared `PeakLimiter`, whose ceiling of about -1.9 dBFS keeps the peaks between samples under -1 dBTP. The limiter should catch only the loudest peaks, not hold the whole mix down.

The form's slide toward its trough is the energy arc and lies outside the target. The same test measures a new genre once it is registered in `Genres`.
