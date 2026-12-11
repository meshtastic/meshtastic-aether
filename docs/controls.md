# Controls

Click or tap the scene, or press H, to show the HUD. It is hidden while the piece plays and draws nothing until opened. The pointer hides after 3 s without movement. For the first 8 s a faint line reads `Click or press H for controls` (`Tap for controls` without a keyboard, `Press Select for controls` on a TV).

The HUD has two parts:

- A status card at the top left: the key and mode, the connection state and node count, the genre and the visual drawn with their icons, any error, and the shortcut line where a keyboard is the usual input.
- A floating toolbar at the bottom center.

The toolbar holds, in order:

- Volume: a button that shows a speaker, or a crossed speaker while muted, and takes focus when the HUD opens. It opens a vertical slider that grows up from it, in 5% steps on an audio taper, so each step sounds about as loud as the last. The speaker sits inset at the bottom of the track: tapping it mutes and unmutes, and moving the slider unmutes. Muting keeps the level and grays the track. A screen reader gets one slider with a Mute or Unmute action. On a remote, Select mutes and Up and Down adjust. The slider closes on a tap outside it, on Esc or Back, or after 4 s untouched.
- Brightness: a button that shows a sun, or an empty sun while the scene is blacked out. It opens the same kind of slider, in 5% steps. The bottom is a true-black field, for an OLED screen in a dark room, and the top is a bright one, for a projector or a lit room. The sun inset at the bottom of the track blacks the scene out and back, and moving the slider brings it back. A screen reader gets a Black out or Restore action. On a remote, Select blacks out and Up and Down adjust.
- Genre: opens the list of genres. Picking one fades the music over to it in about eight seconds, with no cut, and the choice is kept for next time. This list and the Visual list close on Esc or Back, or after 10 s untouched. `--genre ambient|dub|trance|house|lofi|holiday|fireplace` starts a launch on that genre. [Genres](genres/README.md) has a page for each, with a sample for Ambient, Dub, Trance, Melodic House and Lo-Fi.
- Visual: opens a list of the visuals this build offers, which set how the scene is drawn. It starts on Match genre, which draws the visual the playing genre was made with and changes with the genre. Picking a visual by hand keeps it until you pick another or go back to Match genre, and the choice is kept for next time. A switch hands each node over to the new visual at its own moment within about four seconds, so the scene never cuts. The list holds every registered visual except a draft one, and with only one visual there is no Visual button. `--visual <id>` starts a launch on that visual. [Visuals](visuals/README.md) has a page for each, with a clip for Ambient, Constellation, Contour and Strands.
- Headphones: a toggle that places the dry voices to the side of the head instead of panning them for speakers. It is remembered and eases in over a fraction of a second. Leave it off for speakers, where the delay and shading sound wrong.
- Fullscreen: on desktop, on web, and on Android phones and tablets, where it shows or hides the system bars. Hidden on a TV.
- Spatial view: where the device has one, puts the cloud around you ([Spatial view](spatial.md)).
- Settings: opens Settings over the scene while the session keeps playing, with the scene still moving behind its panes. Back or closing Settings returns to the scene. Settings closes by itself after two minutes without a touch, click or key (never while a screen reader is on). A dot on the icon means a newer build is ready to install under Settings > About.
  - Settings > Appearance sets the panes' opacity from 60 to 100 percent (85 by default, saved). The text on them stays opaque.
  - Settings > Speakers chooses stereo, 5.1 or 7.1 for the next session and, while one plays, says which layout its output took.
  - While a session plays, Settings also lists the Debug Panel: the section, the packets the per-node rate limit held back and the nodes held back most, and each parameter with its live value and what moves it. Pin on a row holds that parameter at its value for the rest of the session. Lower and Raise (Reverse for the direction) move it within the same comfort range the mesh drives it through. Press Pin again to hand it back to the mesh. `--tune key=value` sets the same pins at launch (the `tune` extra on Android): see [Mesh-driven parameters](mesh-driven-parameters.md#pins).
- Disconnect: the session's transport icon struck through (Wi-Fi off for Network, Bluetooth disabled, USB off, cloud off for MQTT), or a stop icon in Demo Mode, in the error color.

The music plays in stereo unless you choose 5.1 or 7.1 under Settings > Speakers or launch with `--channels 5.1` or `--channels 7.1` (the `channels` extra on Android). Surround works:

- on desktop, in headless mode and over `--stream`;
- on Android and Android TV 13 and later, over HDMI or USB audio or through Android's spatial audio;
- on iPhone and iPad, over HDMI or AirPlay or through AirPods spatial audio;
- in a browser on a device that reports that many channels (or with `?channels=5.1` on the address).

Surround places each node around the room, with the reverb filling the rear speakers. An output with fewer channels plays stereo.

Under 600 dp the toolbar splits into two rows: volume, brightness, genre and visual above the actions. With a keyboard each button shows a tooltip with its name.

The HUD hides after 15 s without input. It waits while a control is focused or pressed or a screen reader is on.

Reduced motion follows the system setting: Remove animations on Android, Reduce Motion on iOS and macOS, the animations switch on GNOME, and `prefers-reduced-motion` in the browser. While it is on, the HUD only fades, ripples fade where they appear instead of spreading, the cloud and strands move at half speed, and contour lines hold still, in the spatial view too. Windows has no setting the app can read, so it keeps full motion.

The spatial view on a phone (AR) shows the same kind of bar at the bottom, shown and hidden by a tap like the HUD. It holds:

- volume, the genre picker, the visual picker, and headphones, on the session's own controls so they match the flat HUD;
- a brightness slider for the camera image (remembered, with the sun inset blacking the camera out);
- Leave spatial view.

The cloud follows the HUD's brightness and blackout while the view is open. A phone's web AR session has the same brightness slider and blackout over the camera, without the volume and headphones. On an Android XR headset the same bar hangs on its own panel a little below the viewer's gaze, and its brightness slider sets how much of the room shows through: 0 (the default) is the dark field the glows are drawn for.

Disconnect takes two presses within 3 s, from the toolbar button or the D key. The first press tints the button with the error container, shows `Press Disconnect again to confirm` above the toolbar and, for the key, opens the HUD. After 3 s the first press lapses. The second press ends the session and returns to the connect screen without reconnecting. The next launch opens on the connect screen too, unless a connection is chosen again first or a launch flag names one.

Haptics fire where the device has them. A confirmed Disconnect plays a confirm tick. A mute change plays a toggle-on or toggle-off tick, whether it came from the inset speaker, the M key or the slider. Both sliders tick on each step and at their ends, and a blackout plays a toggle tick.

Volume, mute, brightness and the headphone mode are remembered; a blackout is not. Each session ramps the master from silence over 3 s. `--brightness 0-100` starts the slider at that level for that launch. With `--fullscreen` and nothing saved it starts at 100, otherwise 65.

## Android media controls

On Android a session keeps playing with the screen off or the app in the background. It shows in the system's media controls: the notification, the lock screen, a TV's Now Playing and the phone's TV remote. They show the genre as the title and the visual, the source and the nodes heard beneath it, with the æther mark, as a live piece with no scrubber.

- Play and Pause pause the session, Stop ends it, Skip next moves to the next genre, and Next visual changes the visual.
- A call or an alarm pauses it, and it resumes afterwards.
- Another app taking the audio, or unplugging headphones, pauses it until Play.

## Kiosk

`--kiosk` (the `kiosk` boolean extra on Android and Android TV) locks a public install so passers-by can't change it. The HUD keeps volume, brightness, genre, visual, headphones and fullscreen, but has no Settings or Disconnect button. The D key and the macOS File > Disconnect menu item do nothing, and the shortcut line leaves D out. On Android, Back only closes the HUD and never leaves the scene, and the lock holds until the app's process ends, so it survives the window being recreated or reopened from the launcher.

Launch a kiosk with a connection, a launch flag or a saved one, so it starts on the scene. With none it opens on the connect screen, without its Settings button, so someone can still choose one.

On desktop a kiosk also watches the audio output. If the output takes no audio for 10 s (a hung sound card, an output that failed), the app exits with status 3, so a service manager or launcher restarts it. A headless run always watches ([Headless](headless.md)).

```sh
java -jar aether-X.Y.Z-desktop-linux-x64.jar --kiosk --fullscreen --tcp meshtastic.local
adb shell am start -n org.meshtastic.aether/org.meshtastic.aether.MainActivity --ez kiosk true --es tcp meshtastic.local
```

A small status line at the top center names a connection that isn't settled: Connecting, Listening (warming up), `The connection dropped. Retrying.`, or the open error. It shows for 10 s after its text changes, then for 10 s at the start of each minute, at one of four heights in turn so it never sits on the same pixels. The HUD names every state: Connecting, Listening, Connected, Demo Mode, Demo Mode (Replay), and Disconnected.

| Key | Action |
| --- | --- |
| H | HUD |
| F | fullscreen |
| M | mute |
| P | headphones |
| G | genre list |
| V | visual list |
| Up, Down | volume |
| D | disconnect (press twice within 3 s) |
| Esc | close the HUD, else leave fullscreen |
| Select (D-pad center) | HUD |
| Play/Pause | mute |

On a TV remote:

- Back closes the HUD in one press.
- With the HUD closed, Back opens it on "Press Back again to disconnect", and a second Back within 3 s returns to the connect screen. A first press of the Disconnect button needs that button again, not Back.
- On the volume slider, Left and Right move along the toolbar while Up and Down set the volume.
- Back in a slider or list closes only it, and focus returns to its button.
- Each HUD button shows its name while it has focus.
- The connect screen starts on Connect, or on the transport chooser when there is nothing to connect to yet. A text field opens the keypad on Select, so the D-pad passes over it.
- Settings starts on its first topic, and Back from a topic returns to the list.
- Settings > About shows each link's address as text, since a TV has no browser to open it, and the D-pad passes over them.

On macOS the menu bar mirrors the keys: File has Disconnect, View has Enter Full Screen (Ctrl+Cmd+F) and Mute or Unmute, and Window has Minimize. Disconnect and Mute are enabled while a session runs, and Disconnect asks for the same second press as the D key. Windows and Linux draw no menu bar over the picture. On Android, Back closes the HUD, then returns from the scene to the connect screen (on a TV, after the second press above), then leaves the app.
