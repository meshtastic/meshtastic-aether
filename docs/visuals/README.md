# Visuals

A visual is a way the scene can look, as a genre is a way it can sound. Every build lists Ambient, Constellation, Contour, Strands, Holiday and Fireplace. Pick one from the Visual button in the HUD, or start on one with `--visual <id>`. The list starts on Match genre, which draws the visual the playing genre was made with; picking a visual by hand keeps it until you choose again. A switch hands each node over to the new visual at its own moment within about four seconds, so the scene never cuts.

| Visual | Id | Look |
| --- | --- | --- |
| [Ambient](ambient.md) | `ambient` | a slowly turning cloud of glowing orbs |
| [Constellation](constellation.md) | `constellation` | still points of light on a night sky |
| [Contour](contour.md) | `contour` | slow contour lines of the mesh's terrain |
| [Strands](strands.md) | `strands` | swaying strands hung around the compass, each ending in a bead of light |
| [Holiday](holiday.md) | `holiday` | ornaments on a spruce, with snow settling on its boughs |
| [Fireplace](fireplace.md) | `fireplace` | a close-up fire over a bed of coals |

Each draws nodes in their own Meshtastic colors, follows the brightness slider and its blackout, dims gently at night, and fills the Spatial view as well as the flat screen.

The clips on these pages are 12 seconds of the simulated mesh with 400 nodes at 9 PM, rendered offline with the [offline tools](../tools.md); Holiday and Fireplace have none yet. [Write a visual](../visuals.md) covers adding another.
