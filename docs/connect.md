# Connect to a node

The connect screen opens on a connected group of toggle buttons that picks one transport at a time: Network, Bluetooth, USB, WebSocket, and Demo. Each button shows its icon and name when the window has room for every name, and only its icon otherwise, with the name in a tooltip; the pane's heading names the chosen transport. A target lists only the types it supports: Network is desktop, Android and iOS, USB is desktop and Android, and Bluetooth is everywhere but a browser without Web Bluetooth (it needs Chrome or Edge). The group opens on the saved connection's transport while its countdown runs, else on the type you last chose, else on the first type listed: Network, or on web Bluetooth where the browser has it and WebSocket where it does not. On a TV or with a keyboard, focus starts on the selected type.

- Demo: Demo Mode, a scripted five-minute mesh with a simulated DEF CON crowd behind it, no node needed. The button reads Start, and `--demo` does the same at launch.
- Network: an Address field and a Port field (digits only; a blank port means 4403), then Connect. `--tcp host[:port]` connects at launch on desktop, and the `tcp` intent extra does the same on Android.
- Bluetooth: Scan for Bluetooth devices lists each node by name (Unknown Device when it has none), the last five characters of its address, and a signal word (Strong, Good, Fair, Weak, or Signal unknown). Tapping a device connects, so this pane has no connect button. A browser can't scan, so on web the pane has one button, Choose a Bluetooth device, that opens the browser's own device chooser, and picking a device there connects.
- USB: Scan for USB devices lists the serial ports present, likely Meshtastic boards first, each by its board name (on Linux from its `/dev/serial/by-id` name, since many boards report the same USB product) and port. Tapping one connects, and the connection is saved: on Linux it is saved by its stable `/dev/serial/by-id` path. Android asks for USB permission for each device the first time. `--serial PORT` opens a port at launch.
- WebSocket: a `ws://` or `wss://` address, prefilled with the firmware's WebSocket phone API: `wss://meshtastic.local/api/v1/ws` on web, `ws://meshtastic.local/api/v1/ws` in the native apps, which would refuse a stock node's self-signed certificate (ESP32 firmware serves it on ports 443 and 80, meshtasticd on its web server port). A page served over HTTPS, such as a hosted web app, may only open `wss://`, so the browser must trust the node's certificate: open `https://<node>/` once to accept its self-signed one.
- A connect button stays disabled while its fields are invalid, and the field says why. The Go key on the keyboard submits from the Port field and the WebSocket address.
- An unreachable host shows `Couldn't reach host:port. Retrying.` in the status line, and the raw error goes to the log. A connection that fails to start shows its reason on the connect screen.

Desktop, Android, and iOS remember the last Demo Mode, Network, USB, or WebSocket connection. On the next launch a banner reads `Connecting to host:port in N s` (or `Starting Demo Mode in N s`) over a wavy progress bar that fills across 5 s, with Connect now and Cancel. Connect now starts whatever the screen shows, and it is absent while the fields are invalid or Bluetooth or USB is selected. Cancel stops the countdown, and so does any edit to a field or any change of transport. A Bluetooth pick and `--replay` aren't saved and leave the saved connection as it was.

`--ask` shows the connect screen with no countdown: it ignores the saved connection and any `--demo`, `--replay`, `--tcp` or `--serial` on the same command line. A bad `--tcp`, `--serial`, `--look` or `--log-level` value shows its error and doesn't connect.

## Deep links

Aether opens links that follow meshtastic-android's connection links, under its own host: `meshtastic://aether/{path}`, or the same path on the web app, `https://aether.meshtastic.org/{path}` (a snapshot's on `aether-snapshot.meshtastic.org`). On Android the https form opens the app once the site's `.well-known/assetlinks.json` verifies it and opens the web app otherwise. Desktop reads a link given on its command line, and the web app reads the address it was opened at.

| Link | Opens |
|---|---|
| `/connections` | The connect screen, as `--ask` does |
| `/connections?address=t{host}[:{port}]` | Asks `Connect to host:port?`, with Connect and Cancel |
| `/connections?address=s{port}` | The same for a USB serial port, for example `s/dev/ttyUSB0` |
| `/connections?address=wss://{node}/api/v1/ws` | The same for a WebSocket (`ws://` too) |
| `/connections?address=n` | Ends the session and shows the connect screen |

Aether always asks before it connects from a link, as the Android app does, and the question fills the fields with the link's address. A Bluetooth address (`x…`) needs a scan here, so it and any address that can't be read open the connect screen; a `pin` is ignored. Escape the address in a query (`s%2Fdev%2FttyUSB0`) when the link passes through something that would split it. A link sent to the open Android app ends the running session first. Any other path does nothing. A browser blocks TCP, and a web page can't open a USB port by name, so on web only the WebSocket form connects.

The layout follows the window width. Under 600 dp it is one column with the connect button pinned to the bottom. From 600 to 839 dp the column is capped at 560 dp and the host and port fields sit side by side. At 840 dp and wider, or in a window shorter than 480 dp, it splits into two panes: the glyph, name, tagline and countdown banner on one side, and a card with the transports and fields on the other.
