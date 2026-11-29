package org.meshtastic.aether.visual

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.asComposeShader
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

internal actual fun ditheredGradient(): GradientShader? = SkslGradient()

// A Skia shader is fixed once made, so each frame makes one; the frame before's is released, and a recorded picture
// that still draws it keeps its own reference.
private class SkslGradient : GradientShader {
    private val builder = RuntimeShaderBuilder(RuntimeEffect.makeForShader(GRADIENT_SKSL))
    private var last: org.jetbrains.skia.Shader? = null

    override fun shader(top: Color, bottom: Color, start: Offset, end: Offset, keepBlack: Boolean): Shader {
        builder.uniform("top", top.red, top.green, top.blue, top.alpha)
        builder.uniform("bottom", bottom.red, bottom.green, bottom.blue, bottom.alpha)
        builder.uniform("start", start.x, start.y)
        builder.uniform("end", end.x, end.y)
        builder.uniform("keepBlack", if (keepBlack) 1f else 0f)
        last?.close()
        return builder.makeShader().also { last = it }.asComposeShader()
    }
}
