# Aether brand

The spec and styleguide for how Aether looks, sounds, and reads. It sits on top of the Meshtastic client design
standards ([v1.6](https://github.com/meshtastic/design/tree/master/standards)), cited here as "standards" with a
section number. Where this file and the standards disagree, the standards win, except for the waivers listed under
[Color](#color).

The theme lives in `shared/src/theme/`: `AmbientTheme.kt` (scheme, scene light, motion), `Brightness.kt` (the slider's levels) and `AetherType.kt` (type).
Components take every value from `MaterialTheme`; no screen sets its own font, color, shape, or motion spec.

## Positioning

Aether is a listen-only ambient piece for Meshtastic: slow generative music and a matching scene that are complete on
their own and are shaped by the packets heard on the air.

| Aether is | Aether is not |
| --- | --- |
| A piece of music with a scene, made to be left on | A client. It can't message, configure, or map anything |
| Listen-only. It sends nothing to the mesh | A monitor or dashboard. No charts or node lists |
| Complete with no traffic; the packets heard on the air shape it | A sonification. A packet is not a beep |
| A generative MIDI source on desktop | An instrument to play. It takes no MIDI input |

It is for three kinds of people: people who run a node and want something to leave on beside it, musicians who want a
generative MIDI source (Demo Mode is their way in), and people who like ambient and generative work.

The piece is inspired by *Sonorous Reception* (190 South LaSalle, Chicago) and by Brian Eno's *Music for Airports*.
The tagline is a nod to the second.

## Voice

The tagline is **Music for the mesh.** Four words, sentence case, with its period. Don't add a clause to it or set it
in title case. It is the only place the brand is allowed to be lyrical; everything after it is plain.

The secondary line is **Shaped by the packets heard on the air. It only listens.** It says what shapes the piece and
carries the listen-only promise.

Descriptions, by length:

- 130 characters (web meta description, store short description): "A slow, generative ambient piece shaped by the
  packets heard on the air. Aether connects to your Meshtastic node and only listens."
- 80 characters (web manifest, desktop package): "Ambient music shaped by the packets your Meshtastic node hears."

Rules for every string and doc, after standards 11.2 to 11.4:

- **Say that packets shape the piece, not how.** Public copy (the README, store text, release notes, in-app strings)
  never lists which packet fields, telemetry, or signals move which parameter. That reference lives in
  [`mesh-driven-parameters.md`](mesh-driven-parameters.md) and [`design.md`](design.md), for contributors.
- **The mesh has no intent.** Not "the mesh perturbs it" or "nudges" it. Packets shape the piece.
- **No marketing.** No "immersive", "stunning", or "experience". Say what it does.
- **Plain and short.** Contractions are fine ("Couldn't connect"). Serial commas. Sentence case for every label,
  button, and heading.
- **No dated words.** Not "yet", "today", "coming soon", or "currently". Say what is true.
- **Errors say what happened and what to do**, in that order: "Couldn't reach meshtastic.local:4403. Retrying."
- **The name.** "Aether" in every string, title, file, and listing, never "Meshtastic Aether" (see `AGENTS.md`,
  Branding). Say "Aether", not "the app", where a sentence names it. A snapshot build's launcher and installer say
  "Aether Snapshot" and a local build's "Aether Dev", the only qualifiers the name takes, so each reads apart from a
  release installed beside it.

## Terminology

Aether uses Meshtastic's words, as the standards and Meshtastic-Android use them. Don't invent a new name for a
Meshtastic concept.

| Say | Not | Source |
| --- | --- | --- |
| node, device | radio (that is the LoRa transceiver) | standards 11.4 |
| connection (the session with a node) | link | Android `connected`, `disconnect`, `ConnectionState` |
| transport (how the connection is carried) | link type | Android `TransportSelector` |
| Network, Bluetooth, USB | TCP, BT, BLE, serial (in UI) | Android `network`, `bluetooth`, `usb` |
| Demo Mode, Demo Mode (Replay) | demo mesh, replaying a capture | Android `demo_mode`, `demo_mode_replay` |
| Connecting, Connected, Disconnected | Link lost | Android `connecting`, `connected`, `disconnected` |
| Scan for Bluetooth devices | Scan for Bluetooth radios | Android `scan_bluetooth_devices` |
| Scanning… (one ellipsis character) | Looking for radios... | Android `scanning_bluetooth` |
| Unknown Device | Unnamed radio | Android `unknown_device` |
| No USB devices detected | No USB serial devices found | Android `no_usb_devices_seen` |
| Address | Host, node host | Android connections docs |
| MQTT, broker, root topic, PSK | MQTT server, topic prefix, channel password | firmware MQTT module config, Android `mqtt` |
| Debug Panel | Drivers (as a user-facing name) | Android `debug_panel` |

"Link" stays correct where it means a neighbor link in the scene or link quality in the parameter reference.
"TCP" and "WebSocket" appear where the protocol matters: a `ws://` address on the Network pane, the `--tcp` flag, and
contributor docs.

## Wordmark

The wordmark is the name set in Instrument Serif at `displayMedium`, upright and all lowercase, as **æther**. The
ligature is the word's historical spelling, and the display face draws it well. It is artwork only:

- One constant, `WORDMARK` in `shared/src/ui/ConnectLayout.kt`, used by the connect screen's wordmark. Its semantics
  are cleared and set to `contentDescription = "Aether"` and `heading()`, so a screen reader says the name as it is
  spelled everywhere else. A UI test checks both.
- Display sizes only (32 sp and up). Below that, and anywhere the name is text, it is "Aether".
- The ligature is never typed into a string, title, file name, store listing, or doc as the name.
- No æ monogram. The app's mark is the glyph (below); a second mark would compete with it and with the Meshtastic M.

## Glyph

The glyph is the app icon: a luminous green orb with a tilted orbit ring and bright nodes, carrying the official
Meshtastic M mark. It is the launcher icon, favicon, TV banner, and the mark in Settings > About. The M mark is the
official artwork from `meshtastic/design` (`logo/svg`), only scaled and placed in its dark-on-green colorway, never
redrawn, distorted, or recolored. On the Android themed icon, which is one tint, it is cut out of the orb.

The sources are `branding/icon.svg`, `branding/icon-small.svg`, and `branding/icon-foreground.svg`. `scripts/icons.sh`
regenerates the iOS, desktop, and web raster assets and the Android TV banner from them. The Android icon is
hand-ported VectorDrawable XML that follows the foreground source.

## Typography

Two faces, both under the SIL Open Font License and bundled as Compose resources in `shared/composeResources/font/`
(licenses in `NOTICE`):

- **Instrument Serif** for the display and headline roles. One weight, upright and italic.
- **Instrument Sans** for title, body, and label. Regular, Medium, and SemiBold, as static instances of the variable
  font at width 100.

`aetherTypography()` in `AetherType.kt` builds the scale from the M3 baseline, keeping its sizes and line heights:

| Roles | Face | Weight | Tracking | Emphasized |
| --- | --- | --- | --- | --- |
| display | Serif | Regular | -0.02 em | Serif italic |
| headline | Serif | Regular | -0.01 em | Serif italic |
| title | Sans | Medium | baseline | SemiBold |
| body | Sans | Regular | baseline | Medium |
| label | Sans | Medium | baseline | SemiBold |

Use:

- **Ration the serif.** It sets the wordmark, the tagline, and the key and mode line. Not buttons, fields, lists, or
  panel text.
- **One italic per screen.** The emphasized display and headline styles are the serif italic. The tagline uses
  `headlineSmallEmphasized`. Take the italic from the emphasized style, never from a per-component `fontStyle`.
- **Hierarchy in the sans.** `titleMedium` for a pane's heading, `bodyLarge` for sentences, `bodyMedium` in
  `onSurfaceVariant` for supporting text, `labelLarge` for buttons. 16 sp is the body floor (standards 5).
- **No third face.** No monospace for addresses; the web payload matters.
- Don't set changing numbers in the serif. It has no tabular figures.

## Color

The scheme is the standards' dark scheme (8.3) in `ambientColorScheme()`, and every UI color is a Material role on
it. `PaletteSourceTest` holds every key brightness level to the standards palette (7.1 to 7.6).

- **Green is an event.** `primary` (Meshtastic green) is for the one primary action of a screen, the selected
  transport, and a live state. Not data text, outlines, or glows.
- **Tertiary is quiet information.** `tertiary` (Blue 300) for links in Settings and the Debug Panel's values.
- **The toolbar keeps its standard colors.** The vibrant floating-toolbar colors fill a wide slab with saturated green
  that would burn into an OLED screen or a projector left on for days.
- **Error** for Disconnect and failures. Aether has no warning state; don't use the semantic warning color.
- **The supporting spectrum belongs to the scene.** Node colors are computed per node and may use any hue
  (standards 9). They are never a theme role and never a hex in UI code. The interface gets its color by letting the
  scene show through.

Waivers: the app is dark-only, by design, for projectors and night use. The standards' light theme and dynamic color
on Android 12+ are waived.

### Brightness

One brightness slider, 0 to 100 in 5% stops, is the scene's only light control (`Brightness.kt`). Three key levels
carry colors from the standards palette, and every level between blends the two around it, so the scene never leaves
the neutral ramp:

- **30 and below** is Neutral 950 over true black, undithered so an OLED pixel is off, with the deepest night dim.
  Below 30 the colors hold and only the light falls, 5% a stop, to 70% at 0.
- **65**, the default, is Neutral 900 down to Neutral 950.
- **100** lifts the top to Neutral 800 and keeps a high night dim, for a picture a projector or a lit room washes
  out. A fullscreen launch with nothing saved starts here.
- **Blackout**, from the sun inset on the track, turns every pixel off and keeps the level. It is not remembered, so
  a launch never starts black.

## Shape

The stock M3 `Shapes` scale. Round means touchable; square means place.

- Controls take the Expressive morphing shapes: `ButtonDefaults.shapes()`, the connected button group shapes,
  `IconButtonDefaults.shapes()`. Press and selection change the shape; that is where the expressiveness lives.
- Containers stay quiet: lists are segmented rows, text fields keep `shapes.extraSmall`, and no container goes
  rounder than the scale.

## Motion

`MotionScheme.standard()`, not the expressive scheme. The piece is calm, and the expressive springs overshoot.

- Take every spec from `MaterialTheme.motionScheme`: effects specs for fades, spatial specs for size and position.
  No literal `tween()` in UI code.
- Nothing staggers or slides over a running scene. The HUD fades in and out.
- A change of visual never cuts: over about four seconds each node passes from the old look to the new at its own
  moment while the backdrop blends, so the scene keeps its calm and its frame rate.
- `LoadingIndicator` for scans: a slow wave is the piece's own gesture.
- Honor reduced motion where the platform reports it (`ReducedMotion` in `visual-api`): the HUD only fades, ripples
  fade in place, the cloud and strands move at half speed, and contour lines hold still, in the flat scene and every spatial view.

## Iconography

Material Symbols Rounded, as path data in `LinkIcons.kt` and `HudIcons.kt` (the app takes no icon library; the list
is in `NOTICE`). Transport icons match Meshtastic-Android's transport selector:

| Transport | Symbol |
| --- | --- |
| Network | `wifi` |
| Bluetooth | `bluetooth` |
| USB | `usb` |
| MQTT | `cloud` (Android's MQTT settings and status icon) |
| Demo Mode | `play_arrow` |

Brightness in the HUD is `brightness_medium`, and `brightness_empty` while the scene is blacked out.

Genre in the HUD is `genres`, and the genre list marks the chosen genre with `check` in `primary`. The list pops up
over its button like the sliders, one row per genre with its name in `titleMedium` and one line in `bodyMedium` on
`onSurfaceVariant` saying how it sounds, never what moves it. Experimental genres sit under a plain "Experimental"
heading, not a colored badge, and every build lists them. The button is there only while there is a
choice, and a change of genre cross-fades over eight seconds, never a cut.

Visual in the HUD is `palette`, beside Genre, and its list is built the same way. Match genre comes first, its line
naming the visual it draws now, then a divider and one row per visual saying how it looks, never what moves it. A
change of visual hands each node over at its own moment within about four seconds, never a cut. Experimental visuals
are never listed, and the button is there only while there is a choice.

Disconnect in the HUD follows the session's transport: `wifi_off` for Network (TCP or WebSocket), `bluetooth_disabled`,
`usb_off`, `cloud_off` for MQTT, and `stop_circle` for Demo Mode. It keeps the error color and the name "Disconnect"
on every transport.

## Changing the brand

A change to anything above changes this file in the same PR, and a visible change adds a `changelog.d` fragment that
says what a person notices, not the mapping behind it.
