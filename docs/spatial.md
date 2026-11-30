# Spatial view

Spatial view puts the cloud of nodes around you instead of on a screen. Where a device can open it, the HUD's toolbar has a Spatial view button; elsewhere the button isn't there. The session keeps playing while the view is open, and leaving returns to the scene.

| Where | How it opens |
| --- | --- |
| Android phone or tablet | AR over the camera image, through Google Play Services for AR (ARCore). Not on Android TV. |
| Android XR headset | The cloud around you, over a dark field or the room. Needs a headset with the spatial API (Android XR). |
| Web app | A WebXR session: AR on a phone browser that supports it, or a headset's immersive view. |

## On a phone

The first press checks that the phone can run AR, asks for the camera, and offers to install Google Play Services for AR when it is missing. Refusing any of them closes the view with the reason (`This phone can't run AR`, `AR needs the camera`, `AR needs Google Play Services for AR`), and the button works again. Nothing touches the camera or ARCore before that press, and the camera is used only while the view is open.

The cloud starts below the phone and settles onto the first floor ARCore finds. Move the phone slowly to look around. When the room is too dark to track, or the camera sees only a blank wall, the cloud stays in view and turns with the phone, and the hint says so; once there is light enough, it holds its place in the room again.

The music turns with the phone: each new note from a node with a position sounds from that node's direction as the phone faces it, so a node ahead plays in the middle and one behind you plays at the side it is on. A web AR or headset session turns the music with the viewer the same way.

Tap to show the bar at the bottom: volume, the genre picker where there is a choice, the visual picker, and headphones (the same controls as the HUD), a brightness slider for the camera image, and Leave spatial view. The slider is remembered, and the sun inset at the bottom of its track blacks the camera out, leaving only the glows. Back also leaves. The cloud follows the HUD's brightness and blackout while the view is open.

A phone's web AR session has the same brightness slider and blackout over the camera, without volume and headphones.

## On a headset

On an Android XR headset the same bar hangs on its own panel a little below your gaze. Its brightness slider sets how much of the room shows through: 0, the default, is the dark field the glows are drawn for.

The music plays as a sound field fixed in the room, turned with the cloud, so a node with a position keeps sounding from where it hangs as you turn your head. With Settings > Speakers at 5.1 or 7.1 those nodes sound from all around you; in stereo the music stays in front, toward north. A headset's WebXR view has no bar.

## Busy meshes

The view counts toward the node allowance: when its own frames slip, fewer new nodes join an MQTT session, as in the flat scene ([Connect to a node](connect.md)).

See [Controls](controls.md) for the flat HUD and [Updates and privacy](privacy.md) for what the camera and ARCore see.
