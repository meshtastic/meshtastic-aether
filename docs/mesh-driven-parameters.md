# Mesh-driven parameters

A very large parameter space where the mesh turns every dial, so the landscape never repeats: the idea behind iart's *Sonorous Reception*, with the mesh as the lobby.

## Intent

*Sonorous Reception* has 15 instruments, 4 tempos, 7 scales, the hour, the weekday, the weather and a fresh sound for every visitor, all driving a sonic landscape that is always moving. The mesh is a quieter stage: it delivers only 2-4 packets a minute, but every packet carries a dozen facts about a real node. The richness comes from four layers, each mesh-driven:

1. Per event: every packet's own attributes (who, what hardware and role, how far, how strong, where, how charged) shape its note and its ripple. This layer varies on every packet, so it stays alive on a sparse mesh.
2. Landscape: slow, self-normalized signals from the whole mesh move the bed, the texture and the scene.
3. Rotation: the speed, angle and direction of the cloud, driven from both.
4. Gravity: a small physics layer that moves each orb around its place, from link quality, links and packets.

The signals (`MeshMood`, `ParamValues`, the rotation and `VisualClocks`) live in `engine/src/mood`, and every genre and visual reads the same values. The instruments, scales, tempo bands and per-event sonic mappings below are the Ambient genre's, in `genre-ambient`; the visual columns, gravity and orbits are the Ambient visual's, in `visual-ambient`. The other genres and the Constellation, Contour, Strands, Holiday and Fireplace visuals map the same signals their own way. The groove genres' node parts (Dub's loops, Trance's arp steps, Melodic House's melody, Lo-Fi's chops) fade at the genre's own pace on a busy mesh and stretch to about three of the mesh's gaps between packets, at most four minutes, on a quiet one (`NodeFade` in `engine/src/music`).

## Goals

- A large palette: about 15 instruments, 8 scales and 4 tempo bands, chosen by the mesh.
- Every parameter outside the skeleton below has a named mapping from mesh data. Rotation has three: speed, angle and direction.
- The mapping is visible: Settings' Debug Panel lists each parameter, its live value and its driver (or "no data").
- Convincing on the real mesh: signals are measured before they are relied on, and relative signals are self-normalized so they move.

## Non-goals

- The clock skeleton stays: weekday picks the key, time of day picks the mode skeleton and register, and the hour chime, dawn and dusk, the night dim and the Form arc stay. It is *Sonorous Reception*'s own inheritance and a floor for a quiet mesh.
- No learning, no stored history beyond rolling ranges, and no network calls.

## Constraints

- Sparse mesh: rates are log-scaled and self-normalized against their own rolling 24 h range (`WeatherScaler` keeps weather against its own rolling week), so a quiet hour reads as quiet against its own history.
- A signal with no data holds its neutral value and shows "no data". Confidence decays when a source goes silent.
- Neutral equals the constant the parameter replaced, row by row, so nothing changes until the mesh says so.
- Comfort for a projected rotating scene: tilt plus wobble never exceeds 20 degrees off level, angular acceleration is capped, one turn is never faster than 150 s, camera distance is fixed, direction changes decelerate through a stop within 30 s and need hysteresis, and nothing flashes.
- No time-varying phase is a closed-form `sin(2*PI*t/period)` once its period is mesh-driven: each is a phase accumulator.
- No Locrian: any mode bias clamps and changes only at chord boundaries, with hysteresis.
- Pure commonMain Kotlin, deterministic for a seed and a scripted clock, with no per-frame allocation on the read path.

## Layer 1: per event

Every `PacketHeard` carries these, and each drives note and visual parameters directly. Role, hardware, battery, voltage, uptime and altitude come from NodeInfo, DeviceMetrics and Position events and are held per node.

| Attribute | Sonic | Visual |
|---|---|---|
| node role | instrument family (below) | orb core shape weight |
| hardware model | instrument within the family | halo tint offset |
| node number | pitch role, register band, motif, pan seed, vibrato phase | color, depth, breath phase |
| packet kind | articulation: attack, length, brightness | ripple width, ring style |
| hops taken | reverb send, lowpass, echo count, echo decay | ripple life, flash decay, ring count |
| relay byte (resolved) | echo pitch path | relay pulse |
| SNR | velocity | ripple size |
| RSSI | proximity: dryness and filter cutoff | orb nearness (depth bias) |
| via MQTT | shimmer layer on the note | cool tint on the ripple |
| position, bearing, distance | pan, width, lowpass with distance | placement |
| altitude | register offset within the band (high ground rings higher) | z lift |
| battery level | vibrato depth and detune (a low battery wavers, beating at most 2 Hz) | orb flicker rate |
| voltage, powered externally | brightness | orb brightness |
| uptime | note length (an old node rings longer) | halo size |
| payload size | velocity trim | ripple width |
| toUs | call articulation | direct pulse |
| firstThisSession | swell | arrival bloom |
| channel index | stereo offset | hue offset |
| environment readings in the packet | glass-chime pitch from temperature, gain from humidity | orb tint |

## Palettes

Instruments, about 15, are built from the synth blocks (modal, Karplus-Strong, FM, ensemble, polyBLEP, noise): Bell, Marimba, Vibes, Kalimba, Glass chime, Harp, Pluck, Mallet, Gong, Bowed string, Choir pad, Pad, Drone, Sub, Shimmer, plus the pitchless Breath. A node's role picks the family and the hardware model hash picks the voice within the family:

- Router and router-late: Sub, Drone, Gong.
- Repeater: Vibes, Glass.
- Tracker and TAK: Harp, Pluck, Kalimba.
- Sensor: Glass, Kalimba, Bell.
- Client-base: Choir, Bowed.
- Client, client-mute, client-hidden and unknown: Marimba, Bell, Mallet, Bowed.

Packet kind stays as articulation.

Scales, 8: Ionian, Dorian, Mixolydian, Lydian, Aeolian, Phrygian, major pentatonic and minor pentatonic (no Locrian). The clock skeleton picks a base and the mesh moves it: valence (link quality and weather warmth) leans bright or dark by at most one step, many senders on a calm mesh (how far relative senders run ahead of relative activity) open toward pentatonic, and a busy mesh stays modal. Changes happen at chord boundaries with hysteresis.

Tempo bands, 4: phrase speed (motif step length, answer gap, loop stretch) follows relative activity at 0.5x, 0.75x, 1x and 1.5x. The grid stays at 0.25 s, which is inaudible at this density.

## Layer 2: landscape

Each signal is self-normalized to its own rolling 24 h range, with a stated smoothing, a no-data neutral and a decaying confidence.

| Signal | From | Notes |
|---|---|---|
| activity | packets per minute, log, relative to its own 24 h range; averaged with the radio's own heard rate (unique packets a second from LocalStats: the mean since boot at the first report, then the change between reports, reboots re-seeding) when our node reports it | tau 5 min, with a fast layer below; the radio's rate is the only source before the first packet and stands in for the part of the packet average still filling, trusted as far as the uptime its reports cover (full at 30 min); the 60 s pace behind quiet and density is the packets' own once filled |
| surge | each packet adds a small decaying impulse | tau 20 s |
| silence | time since the last packet, log 10 s to 10 min | drives idle floor, reverb wet, loop stretch |
| reach | mean hops, relative; the node database's hops_away at connect seeds it | tau 15 min |
| linkQuality | mean SNR margin above the modem preset's demodulation floor, relative; the node database's SNR at connect seeds it | tau 15 min |
| senders | distinct senders in the last 45 min; the node database's last_heard at connect seeds it | relative |
| chat | texts and direct messages, decaying accumulator | tau 10 min |
| arrival | distinct new senders, windowed (not the connect snapshot) | tau 15 min |
| weather | per-node deltas then median, so a changing reporting set does not shift it | temperature, humidity, pressure, lux, wind; trends over 3 h need 3 h of data, else neutral |
| windGust | wind_gust and wind_lull from the proto | tau 2 min |
| congestion | the connected node's channel utilization only | tau 2 min |
| interference | noise floor and bad-receive delta from LocalStats, using uptime for reset detection | only when the connected node reports LocalStats (never over MQTT); joins channel use in the detune fallback |
| duplication | share of received packets that were rebroadcast copies, LocalStats deltas | joins silence in the reverb wet fallback |
| online | nodes online over the node database, LocalStats | joins senders in density |
| friction | routing reports of failed deliveries (no route, retransmits spent, timeout) | tau 5 min; adds up to 0.15 to tension, 0 with none |
| burstiness | coefficient of variation of the gaps between packets over 10 min, CV 0.6 (even drip) to 1.4 (clumped) as 0..1, so random arrivals read 0.5; neutral until 8 gaps, fully trusted at 32 (a few gaps say little), and a dropped link's silence is not a gap | drives Ambient's bed loops (an even drip opens them, clumps close them, by up to 0.25) and the visual drift period (clumps quicken it) |
| scheduled | share of packets from beaconing nodes that landed within a fifth of their own period (machine against human traffic), running over about 50 packets | 0.5 at confidence 0 until a beaconing node sends again; confidence ramps over 20 judged packets |
| backbone | how many of the top 3 relay bytes carry at least a tenth of the relayed packets, over 45 min; a packet heard straight from its origin carries the origin's own byte and is not counted | connected only (MQTT carries no relay byte); 0 with none, trusted from 20 relayed packets |

Beacon rhythm and relay backbone (`NodeRhythm`, `RelayTally`; in session only, fixed memory, nothing allocates per packet). A node's period is learned per packet kind, because a node mixes timers (position, telemetry, node info): the median of its last 7 gaps, once 4 gaps are in and at least 75 percent sit within a fifth of the median; on two real radios (203 and 192 nodes over 61 h and 48 h, kinds not told apart) 21 and 17 nodes cleared that at some point, about 4 at a time and never more than 8, most on 1 h or 3 h timers, and the busiest nodes did not, so a node that fails it keeps today's behavior and never loops. A gap of two or three periods is lost beacons and leaves the period alone; any other gap is learned from, so a node that changes pace drops its old period. Ambient: a beaconing node (20 s to 3.5 h) gets a soft memory-voice echo half a period after each beat of its most regular clock, scaled up to 1.6 by `scheduled`; a beaconing node with no packet of any kind for 2 to 3 periods fades (to 0.35) in its memory-loop notes, session hum and orb light; heard again after 2.5 periods or more (one lost beacon is not a return) it plays a rising two-bell resolve onto its own pitch. The picture gets the fades and relay shares as a copy made on the composer's thread. The relay byte names a node only when one known node has that low byte. The drone strikes up to 35 percent harder as `backbone` fills (real meshes concentrate about 70 percent in one relayer, so presence is read, not share); a new first-place relayer that holds 10 minutes at 20 percent or more asks for a chord change; and edges touching a relayer are drawn up to 2.05 times wider at a 0.7 share.

Landscape mappings: the chord interval runs 480 to 120 s from activity; loop periods stretch from silence (long when quiet); reverb size comes from humidity, reach and silence (renormalized, not additive past 1); reverb wet from silence and humidity; brightness from temperature, link quality and lux; detune from pressure and interference; ensemble depth from wind; echo delay and the visual echo-ring spacing from congestion (one driver for both); echo decay from reach; ornament slot TTL from congestion; pad level from senders; idle floor from silence; flash decay and ripple life from reach; stereo width from the spread of positioned senders; haze from the encrypted share; and background hue from temperature and saturation from humidity within the brand palette.

Built: the signals turn the rotation, phrase speed, mode lean, the pull toward pentatonic, gravity and the visual clock periods, and the haze follows the encrypted share. The chord interval follows activity (centered from 480 s quiet to 120 s busy; the full 120 to 480 s draw without trusted activity). A reported sensor still drives its texture, and without one the mesh stands in: reverb size from reach and silence, reverb wet from silence, detune from the median channel use, and the shimmer from charging batteries. Density and tension read our node's channel utilization, else the median of the nodes reporting it, and without either its weight goes to the trusted signals; brightness follows link quality only as far as it is trusted. The other mappings in the paragraph above are not built; they wait on what the coverage log shows moves.

## Layer 3: rotation

Angular velocity is integrated state, never a closed-form phase.

- Speed: the base comes from relative activity, one turn per 1200 s (quiet) down to 150 s (busy), plus a per-packet push. Each packet adds a small decaying angular impulse, visible within seconds of a packet, so it works at 3 packets a minute; the push shrinks with the packets of the last few seconds, so a busy mesh turns harder than a calm one without pinning it.
- Angle (axis tilt): tilt comes from the absolute pressure trend (median of per-node deltas over 3 h), 4 to 14 degrees, with wobble amplitude of 1 to 6 degrees from wind, else from the median channel use (0 to 50 percent), else from relative senders (neutral 3). Tilt plus wobble is capped at 20. With no weather data, relative reach drives the tilt.
- Direction: the first signal with data wins: pressure trend (rising is clockwise), temperature trend (warming is clockwise), battery trend (only nodes whose level moved), then activity trend over 30 minutes. A flip decelerates to a stop and turns within 30 s, with hysteresis and a 30 minute minimum between flips.
- Breathing, drift, anchor breath and orb breath each keep a phase accumulator, so a driven period never jumps their phase.
- Their periods are mesh-driven (`VisualClocks`), each a power of two of its signal's distance from neutral, weighted by confidence, so no data holds 1.0: the cloud and orb breathing from relative activity (0.7 octave either way, busy is quicker); the drift from tension, the confidence-weighted mean of busy activity and a poor link (0.6 octave, tense is quicker); the anchor ring from link quality (0.4 octave, a strong link is slower). All of these reach an MQTT listener too. The scene eases each scale over 10 s, inside the clocks' 0.25 to 4 range, and the flat scene, phone AR and the headset read the same clocks.

## What real meshes send

Telemetry is uneven, so the mappings lean on what nearly every node reports. Two real event captures (Burning Man 2025: about 1,470 nodes sending telemetry over 10 days; DEF CON 33: about 1,190 nodes over 8 days) agree with a home node's log and node database:

- Device metrics are on about 99.5 percent of telemetry-sending nodes: battery level (101, external power, on 40 to 53 percent of nodes), voltage, channel utilization, transmit airtime and uptime.
- Environment metrics are on 3 to 4 percent of nodes: temperature 3 to 4 percent, humidity about 2, and lux and pressure under 2 each.
- Wind, rain, soil, air quality, health and host metrics appear in none of them. Local stats come from your own node, rarely over the air.
- Position carries altitude on 94 to 97 percent of packets, and every NodeInfo carries a hardware model; most nodes are CLIENT.

So the wobble takes wind when a node reports it, else the median channel use of the nodes reporting it (on nearly every mesh), else relative senders. Pressure and temperature remain the first choices for tilt and direction, but on most meshes those fall through to reach and the battery or activity trend.

## Layer 4: gravity and orbits

A small physics layer moves each orb within 0.16 unit-disc units of the place the layout gave it, so the map stays readable. It adds no draw calls and costs a few thousand pair operations a frame.

- Orbits: each orb circles its place on a ring. The period follows Kepler's third law with the distance from our node (angular speed `0.35 rad/s` at half the radius, falling as `r^-1.5`, capped at `1 rad/s`), and the ring turns the way the cloud is turning. The ring is `0.07` wide for a node that is unheard and shrinks by up to 70 percent as the node's smoothed RSSI goes from -120 to -40 dBm and gravity rises.
- Links: an edge is a real hearing. Our node draws one to the origin of a packet it heard at hop 0, or to the last relay when the relay byte names one known node; an MQTT gateway's copy draws one the same way to the gateway, every gateway's copy counting; and neighbor reports and traceroute legs add theirs. Each edge pulls its two nodes toward each other, in proportion to gravity, its freshness (fading over 5 minutes) and its weight: 0.3 to 1 from the hearing's SNR (-20 to 10 dB, 0.65 when unknown), each new reading moving it halfway. The same strength sets its light in the flat scene and the AR and headset views. Our node is fixed at the origin, so a node linked to it leans toward the center.
- Packets: each packet kicks its node by up to `0.12` units a second in a direction that is a fixed function of the node and its kick count. The spring to the ring brings it back within seconds.
- Gravity, the one parameter: `0.5` plus the link-quality signal's distance from neutral, weighted by its confidence, so a mesh whose mean SNR is rising against its own history clumps and rings tighten, and a falling one loosens. It holds `0.5` with no link data and shows "no link data" in the Debug Panel. It eases over 10 s like the rotation parameters.

## Architecture

```
MeshEvent ─▶ MeshMood (composer tick) ─▶ ParamValues (immutable, in TickResult)
                                            ├─▶ Texture (generated from it)
                                            ├─▶ Composer / Synth
                                            └─▶ Scene and Projection (ease toward it per frame)
Debug Panel: lists each parameter, value, driver or "no data" (metadata over plain functions)
```

- `MeshMood` is the one source of truth for rate, SNR and utilization. It runs inside the composer tick off the main thread, `TickResult` carries an immutable `ParamValues` to the UI thread, and the scene eases toward it per frame.
- Mappings are plain, tested functions. The Debug Panel table is metadata describing them, since a generic table cannot express the rotation state machine or the driver fallbacks.
- Events: `NodeSeen` carries role and hardware, `Health(node, batteryPct, voltage, uptime)` carries device metrics, `Stats` carries LocalStats with uptime, and `Environment` carries wind direction, gust and lull. RSSI is on `PacketHeard`.

## Pins

Each Debug Panel row has a Pin, which holds that parameter at its value for the rest of the session in place of what the mesh drives; Lower and Raise move a pinned value one step, and Reverse flips a pinned direction. `--tune key=value` sets the same pins at launch, for an install or an offline render (`./kotlin run -m tools`, every render). Keys are the row names with dashes: `turn-time`, `rotation-direction` (`clockwise` or `counter-clockwise`), `tilt`, `wobble`, `phrase-speed`, `mode-lean`, `pentatonic-bias`, `gravity`, `breath-period`, `drift-period` and `anchor-period`. Join several with commas or repeat the flag: `--tune tilt=8,wobble=2`.

`ParamPins` (`engine/src/mood/ParamPins.kt`) applies them inside `MeshMood`, so every genre, visual and the Debug Panel see the same pinned values, and a pinned row shows "pinned" as its driver. A pin stays inside the range the mesh drives: the turn time between 150 s and 1200 s, tilt and wobble together at most 20 degrees (the tilt kept first), the phrase speed on its four bands, the lean -1 to 1, the bias and gravity 0 to 1, and the clock periods within their octaves. The rotation still eases toward a pinned target under the same acceleration and flip rules. Pins are not saved; each session starts from the launch's `--tune` or none. There is no gain on the signals themselves: they normalize against their own rolling range, so a gain would have no stable meaning.

## Coverage log

The app logs a coverage line ten minutes after the link comes up and then hourly: how many distinct nodes reported each telemetry field (temperature, humidity, pressure, lux, wind, battery, voltage), the role and hardware distribution, and whether the connected node delivers LocalStats over the phone API. Layer 2 mappings are built only on signals the coverage shows move; the rest stay listed as not built.

A 6 hour live run on a real mesh (212 nodes) reported temperature from 6 nodes, humidity 3, pressure 0, lux 3, wind 0, battery 20 and voltage 18, with LocalStats delivered. Roles were CLIENT 149, CLIENT_BASE 24, CLIENT_MUTE 15, ROUTER 13 and SENSOR 1.

## Demo mode

The scripted demo sweeps the signals and the per-event attributes so every mapping is visible in five minutes with no node: traffic rises and falls, a router, a tracker and a sensor each speak, one node runs low on battery, one sits on high ground, one packet arrives by MQTT, and a pressure fall reverses the rotation once per session (the first pass carries three hours of pressure history to make that possible).

## Testing

- Behavioral tests of the plain functions with hand-computed expectations, not the table against itself: a quiet hour against a busy 24 h range reads low; activity at its range minimum and maximum gives the stated speeds; the per-packet push decays; the speed floor of 150 s holds; a flip passes through zero within 30 s and not inside hysteresis; tilt plus wobble never exceeds 20 degrees; neutral mood reproduces the replaced constants; phase accumulators never jump when a period changes.
- Palette: the same role and hardware always give the same voice, every role maps into its family, no mode bias reaches Locrian, and changes happen only at chord boundaries.
- Signals from hand-built event streams, with no NaN for empty, flat or single-sample input, and LocalStats deltas that survive an uptime reset.
- Coverage line format and counts from a fake stream.

## Status

Built:

- The per-event layer and palettes, `MeshMood` with `ParamValues`, the rotation (speed, tilt and wobble, direction), gravity and orbits, the coverage log, the Debug Panel and the demo sweep.

Not built:

- The landscape mappings beyond those listed as built in Layer 2.

## Tuned in code

Curve shapes inside the stated ranges, the confidence ramp, the exact Debug Panel layout, how instruments are voiced from the blocks, and the order of table rows are set in the source.
