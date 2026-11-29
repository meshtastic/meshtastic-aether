package org.meshtastic.aether.visual

import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope

/** Whether [drawQuads] can draw here; Android draws vertices on the GPU only from Android 10. */
internal expect val canDrawQuads: Boolean

/** Draws [batch]'s squares with [paint], whose shader is the texture they sample, tinted by their vertex colors. */
internal expect fun DrawScope.drawQuads(batch: QuadBatch, paint: Paint)
