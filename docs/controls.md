# Controls

Click or tap the scene, or press H, to show the HUD. It is hidden while the piece plays and draws nothing until opened. The pointer hides after 3 s without movement, and for the first 8 s a faint line reads `Click or press H for controls` (`Tap for controls` without a keyboard, `Press Select for controls` on a TV).

The HUD has a status card at the top left (the key and mode, the connection state and node count, any error, and the shortcut line where a keyboard is the usual input) and a floating toolbar at the bottom center. The toolbar holds, in order:

- Volume: a button that shows a speaker, or a crossed speaker while muted, and takes focus when the HUD opens. It opens a vertical slider that grows up from it, in 5% steps on an audio taper, so each step sounds about as loud as the last. The speaker sits inset at the bottom of the track: tapping it mutes and unmutes, and moving the slider unmutes. Muting keeps the level and greys the track. A screen reader gets one slider with a Mute or Unmute action, and on a remote Select mutes and Up and Down adjust. The slider closes on a tap outside it, on Esc or Back, or after 4 s untouched.
- Look: one button that shows the current look's icon and opens a menu of Standard, Projector and OLED night, each with its icon and a check on the selected one. The HUD stays up while the menu is open.
- Headphones: a toggle that places the dry voices to the side of the head instead of panning them for speakers. It is remembered and eases in over a fraction of a second. Leave it off for speakers, where the delay and shading sound wrong.
- Fullscreen: on desktop, on web, and on Android phones and tablets, where it shows or hides the system bars. Hidden on a TV.
- Settings: opens Settings over the scene while the session keeps playing. Back or closing Settings returns to the scene. A dot on the icon means a newer build is ready to install under Settings > About. While a session plays, Settings also lists the Debug Panel: the section, and each parameter with its live value and what moves it.
- Disconnect: the session's transport icon struck through (Wi-Fi off for Network and WebSocket, Bluetooth disabled, USB off), or a stop icon in Demo Mode, in the error color.

Under 600 dp the toolbar splits into two rows, volume and look above the actions. With a keyboard each button shows a tooltip with its name.

The HUD hides after 15 s without input, and it waits while a control is focused or pressed or a screen reader is on.

Disconnect takes two presses within 3 s, from the toolbar button or the D key. The first press tints the button with the error container, shows `Press Disconnect again to confirm` above the toolbar and, for the key, opens the HUD. The second press ends the session and returns to the connect screen with no countdown. After 3 s the first press lapses.

Haptics fire where the device has them: a confirmed Disconnect plays a confirm tick, and a mute change plays a toggle-on or toggle-off tick, whether it came from the inset speaker, the M key or the slider. The volume slider ticks on each step and at its ends.

Volume, mute and the headphone mode are remembered, and each session ramps the master from silence over 3 s. `--look` picks the palette for that launch (Standard, Projector or OLED night). With `--fullscreen` and no saved choice the look is Projector, otherwise Standard.

A small status line at the top center names a connection that isn't settled: Connecting, Listening (warming up), `The connection dropped. Retrying.`, or the open error. It shows for 10 s after its text changes, then for 10 s at the start of each minute, at one of four heights in turn so it never sits on the same pixels. The HUD names every state: Connecting, Listening, Connected, Demo Mode, Demo Mode (Replay), and Disconnected.

| Key | Action |
| --- | --- |
| H | HUD |
| F | fullscreen |
| M | mute |
| P | headphones |
| Up, Down | volume |
| D | disconnect (press twice within 3 s) |
| Esc | close the HUD, else leave fullscreen |
| Select (D-pad center) | HUD |
| Play/Pause | mute |

On a TV remote, Back closes the HUD in one press and then returns to the connect screen, and on the volume slider Left and Right move along the toolbar while Up and Down set the volume.

On macOS the menu bar mirrors the keys: File has Disconnect, View has Enter Full Screen (Ctrl+Cmd+F) and Mute or Unmute, and Window has Minimize. Disconnect and Mute are enabled while a session runs, and Disconnect asks for the same second press as the D key. Windows and Linux draw no menu bar over the picture. On Android, Back closes the HUD, then returns from the scene to the connect screen, then leaves the app.
