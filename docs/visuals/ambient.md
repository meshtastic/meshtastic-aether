# Ambient

*A slowly turning cloud of glowing orbs, laid out by bearing around your node.* The default visual.

<video controls muted loop playsinline preload="none" poster="media/ambient.jpg" src="media/ambient.mp4"><img src="media/ambient.jpg" alt="The Ambient visual: a cloud of glowing orbs"></video>

Each node is a soft glowing orb, placed by where it is relative to your node (or at a place of its own when its position is unknown), and the whole cloud turns slowly, tilting and wobbling a little, sometimes reversing. Orbs brighten when their node is heard and fade when it goes quiet, and each circles its place on a small orbit. Faint lines join nodes that heard each other, a ripple spreads from an orb when its note sounds, and a pulse travels in toward the center. A faint haze and a background gradient that follows the time of day sit behind it all.

- Id: `ambient` (`--visual ambient`)
- Spatial view: the cloud stands around you, with ripples as rings that face you

[`design.md`](../design.md#visual) describes how it is built.
