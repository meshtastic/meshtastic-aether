# Connect to a node

The connect screen opens on a connected group of toggle buttons that picks one transport at a time: Network, Bluetooth, USB, MQTT, and Demo. Each button shows its icon and name when the window has room for every name, and only its icon otherwise. The pane's heading names the chosen transport.

A target lists only the types it supports:

- Network is everywhere. On web it takes only a WebSocket address.
- USB is desktop and Android.
- Bluetooth is everywhere but a browser without Web Bluetooth (it needs Chrome or Edge).

The group opens on a deep link's transport while it asks, else on the type you last chose, else on the first type listed, Network. On a TV or with a keyboard, nothing takes focus until the first D-pad or Tab press.

- Demo: Demo Mode, a scripted five-minute mesh with a simulated DEF CON crowd behind it, no node needed. The button reads Start, and `--demo` does the same at launch.
- Network: an Address field and a Port field (digits only; a blank port means 4403), then Connect. `--tcp host[:port]` connects at launch on desktop, and the `tcp` intent extra does the same on Android. An address that starts with `ws://` or `wss://` connects over WebSocket instead and hides the port.
  - On web the address must be a WebSocket one, prefilled with the firmware's WebSocket phone API: `wss://meshtastic.local/api/v1/ws` (ESP32 firmware serves it on ports 443 and 80, meshtasticd on its web server port).
  - The native apps take `ws://` for a stock node, since they would refuse its self-signed certificate.
  - A page served over HTTPS, such as a hosted web app, may only open `wss://`, so the browser must trust the node's certificate: open `https://<node>/` once to accept its self-signed one.
- Bluetooth: Scan for Bluetooth devices lists each node by name (Unknown Device when it has none), the last five characters of its address, and a signal word (Strong, Good, Fair, Weak, or Signal unknown). Tapping a device connects, so this pane has no connect button. A browser can't scan, so on web the pane has one button, Choose a Bluetooth device, that opens the browser's own device chooser, and picking a device there connects.
- USB: Scan for USB devices lists the serial ports present, likely Meshtastic boards first, each by its board name and port. On Linux the board name comes from its `/dev/serial/by-id` name, since many boards report the same USB product. Tapping one connects, and the connection is saved (on Linux by its stable `/dev/serial/by-id` path). Android asks for USB permission for each device the first time. `--serial PORT` opens a port at launch.
- MQTT: a Broker, a Root topic and a PSK on one row, prefilled for the public broker (`mqtt.meshtastic.org`, root topic `msh/US`).
  - A bare host or `host:port` connects over plain TCP on 1883 as the firmware does, `tls://` uses TLS (8883 by default), and `ws://` or `wss://` a WebSocket.
  - On web only a WebSocket address works, and the public broker has none (only 1883 and 8883 are open), so on web the field starts empty for your own broker's address.
  - The public broker's shared login is applied for you. Any other broker adds a Username and Password row.
  - Aether subscribes to the root topic's protobuf packets and map reports (`<root>/2/e/#` and `<root>/2/map/#`, and one level down for regional roots such as `msh/US/CA`) and never publishes.
  - Packets on any channel left on the default key decrypt, and the PSK field takes one private channel's base64 key. Anything else plays as encrypted. A packet several gateways relay plays once.
  - A region's broker carries thousands of nodes, so Aether lets in as many as the device can draw without slowing down, never fewer than 200. The window grows while frames keep the device's own pace (a TV that runs at 30 fps grows against 30, not 60) and shrinks when they slip, the Spatial view's frames included. When the window is full, a node heard only once gives its place to a new one after 20 seconds of silence, and a node heard again after two minutes, so a fresh connection keeps hearing new nodes.
  - Up to about 100 packets a second pass, and the music thins dense traffic rather than dropping it.
  - `--mqtt` listens at launch to the public broker on `msh/US`, `--mqtt BROKER` to another broker without a login, and `--mqtt-topic ROOT` sets the root topic. On Android the `mqtt` extra takes the broker (`--ez mqtt true` for the public one) and `mqtt_topic` the root topic.
- A connect button stays disabled while its fields are invalid, and the field says why. The Go key on the keyboard submits from the Port field, or from the address when the port is hidden.
- An unreachable host shows `Couldn't reach host:port. Retrying.` in the status line, and the raw error goes to the log. A connection that fails to start shows its reason on the connect screen.

Desktop, Android, and iOS remember the last Network, USB, WebSocket, or MQTT connection and reconnect to it as soon as the app opens, with no countdown.

- Demo Mode never starts by itself: after a demo the app opens on the connect screen with Demo chosen, and Start plays it.
- Disconnect (or Back) returns to the connect screen, and the next launch opens there too with the saved connection still filled in. Choosing a connection turns reconnecting at launch back on.
- A Bluetooth pick and `--replay` aren't saved and leave the saved connection as it was.
- Launch flags apply to that launch only: `--demo`, `--tcp`, `--serial`, `--mqtt` and the others never replace the saved connection or any setting.

`--ask` shows the connect screen without reconnecting: it ignores the saved connection and any `--demo`, `--replay`, `--tcp`, `--serial` or `--mqtt` on the same command line. A bad `--tcp`, `--serial`, `--mqtt`, `--mqtt-topic`, `--brightness`, `--log-level`, `--genre`, `--channels`, `--visual` or `--tune` value shows its error and doesn't connect.

## Deep links

Aether opens links that follow meshtastic-android's connection links, under its own host: `meshtastic://aether/{path}`, or the same path on the web app, `https://aether.meshtastic.org/{path}` (a snapshot's on `aether-snapshot.meshtastic.org`). On Android the https form opens the app once the site's `.well-known/assetlinks.json` verifies it, and opens the web app otherwise. Desktop reads a link given on its command line, and the web app reads the address it was opened at.

| Link | Opens |
|---|---|
| `/connections` | The connect screen, as `--ask` does |
| `/connections?address=t{host}[:{port}]` | Asks `Connect to host:port?`, with Connect and Cancel |
| `/connections?address=s{port}` | The same for a USB serial port, for example `s/dev/ttyUSB0` |
| `/connections?address=wss://{node}/api/v1/ws` | The same for a WebSocket (`ws://` too) |
| `/connections?address=n` | Ends the session and shows the connect screen |

Aether always asks before it connects from a link, as the Android app does, and the question fills the fields with the link's address. A Bluetooth address (`x…`) needs a scan here, so it and any address that can't be read open the connect screen. A `pin` is ignored. Escape the address in a query (`s%2Fdev%2FttyUSB0`) when the link passes through something that would split it. A link sent to the open Android app ends the running session first. Any other path does nothing. A browser blocks TCP, and a web page can't open a USB port by name, so on web only a WebSocket address connects.

The layout follows the window width:

- Under 600 dp it is one column with the connect button pinned to the bottom.
- From 600 to 839 dp the column is capped at 560 dp and the host and port fields sit side by side.
- At 840 dp and wider, or in a window shorter than 480 dp, it splits into two panes: the glyph, name, tagline and a deep link's banner on one side, and a card with the transports and fields on the other.
