package org.meshtastic.aether.visual

import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope

/** Whether [drawFans] can draw here; Android draws vertices on the GPU only from Android 10. */
internal expect val canDrawFans: Boolean

/** Draws [batch]'s discs with [paint]: opaque white, no shader, so the vertex colors are the color. */
internal expect fun DrawScope.drawFans(batch: FanBatch, paint: Paint)

/** Draws [batch]'s triangles with [paint]: opaque white, no shader, so the vertex colors are the color. */
internal expect fun DrawScope.drawMesh(batch: MeshBatch, paint: Paint)
