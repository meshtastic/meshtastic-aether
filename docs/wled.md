# WLED lights

<video controls muted loop playsinline preload="none" poster="wled-media/strip.jpg" src="wled-media/strip.mp4"><img src="wled-media/strip.jpg" alt="A 144 LED strip showing Demo Mode, one soft dot of color for each node"></video>

The strip above is Demo Mode's output, captured by `tools ddp` (see [Offline tools](tools.md#ddp)). No WLED is needed to try the lights: `ddp` listens for the same DDP and draws it.

The desktop and Android apps, and a headless run, can paint the scene on a [WLED](https://kno.wled.ge/) light strip on your network. Enter the controller's address under Settings > Lights, or name it at launch with `--wled host[:port]`, and set how many LEDs the strip has (`--wled-leds N`, 60 by default). On Android the same flags are the intent extras `wled` (a string) and `wled_leds` (an int or a string). The lights start with the next session, Demo Mode included, and stop when it ends. A launch flag stands in for the saved value for that launch only.

Android 17 asks for the local network permission when the lights start, in Demo Mode and over MQTT too. The music plays whether or not it is allowed.

- Each node holds its own run of the strip in its node color, the one the scene draws it in. They hang by their bearing from your node, as the Strands visual hangs them: north in the middle, south at both ends, and your own node in the middle too. A node with no position takes a place of its own.
- A node rests dim, flares when its note plays and flashes when it is heard. The music's own notes lift the whole strip a little as they sound, and the strip dims at night with the scene.
- With more nodes than LEDs, nodes share an LED and their colors mix, each of red, green and blue at the brightest of them, so a red and a green node show yellow. Until your own node or another is known, the strip stays dark.

Aether sends DDP over UDP to port 4048, the realtime protocol WLED listens for by default, about 30 frames a second. Give a port only when the controller listens elsewhere. Aether caps a strip at 1920 LEDs, four packets a frame: WLED shows a frame at its last packet whatever the count, but its late-packet filter assumes four. A controller that gets a new address (a new DHCP lease, a moved `.local` name) is found again within a minute, and the Lights settings say whether Aether is sending to it, can't find it or can't send. When Aether stops sending, WLED waits out its realtime timeout (2.5 s by default) and goes back to its own effect, so nothing needs switching off. Use the controller's IP address if its `.local` name doesn't resolve on your network.

iOS and the web have no lights: a browser can't send UDP.
