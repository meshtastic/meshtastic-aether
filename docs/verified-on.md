# Verified on

| Target | Built | Tests | Run |
| --- | --- | --- | --- |
| jvm (Linux) | yes | shared, tools and Compose UI tests pass | offline renders only on Linux |
| jvm (macOS, M4) | yes | - | 6 h live run against a real mesh (about 210 nodes): 59.9 fps, p95 18 ms, 340 MB, about 27% of one core, LocalStats delivered, no warnings. On JetBrains Runtime the visible window holds 60 fps |
| wasmJs | yes | shared tests pass in the browser runner | Chrome on Linux: the connect screen, and the Bluetooth chooser path against a stubbed `navigator.bluetooth`; never against a node |
| Android TV | release build | - | Chromecast with Google TV (Android 14) over TCP: HUD, remote keys and Back checked; about 27 fps under a 150-node simulated mesh (GPU bound), audio thread under half a core, no underruns |
| Android phone or tablet | compiles | - | never run |
| iOS | shared compiles for the simulator | see `docs/design.md` | never run |
| Bluetooth | - | - | not exercised on a live node |
| USB serial | - | port labels tested | not exercised on a live node |
| Self-update | - | manifest, digest and signer checks tested | desktop jar on Linux against a local manifest: checked, installed and restarted on the new build; the Android install was never run on a device |

The live run was watched through the log and frame statistics; nobody sat through it to judge the sound or the visuals. The real mesh sent no pressure or wind reports (6 nodes with temperature, 20 with battery), so those paths are proven only by tests and the demo.
