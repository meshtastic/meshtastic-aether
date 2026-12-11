# Contour

*Slow contour lines of the mesh's terrain, each node a small ring.*

<video controls muted loop playsinline preload="none" poster="media/contour.jpg" src="media/contour.mp4"><img src="media/contour.jpg" alt="The Contour visual: contour lines on a dark map with nodes as small rings"></video>

The map's terrain is made from the altitudes nodes report, your own node's at the center, falling away to the lowest reported height at the rim so every line closes on itself. The lines are drawn at even heights across it, every fourth a little bolder. Nodes stand at their bearing from your node, nearer ones nearer the center, as in Constellation. The terrain eases to a new shape when nodes move, and the lines creep slowly uphill, one spacing in about 45 seconds. A node is a small ring in its own color, a thin ring goes out from it when it is heard, and short dashes travel between nodes that heard each other. Lines and rings only, no glow. With no altitude reported by any node, or once the terrain has eased to less than a meter between its lowest and highest, no lines are drawn and the map shows only the rings and dashes.

- Id: `contour` (`--visual contour`)
- Spatial view: each line stands at its own height, so you stand in a clearing among rings stacked like terraces
