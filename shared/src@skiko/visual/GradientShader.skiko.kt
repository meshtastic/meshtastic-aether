package org.meshtastic.aether.visual

import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.asComposeShader
import androidx.compose.ui.graphics.skiaPaint
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

internal actual fun ditheredGradient(): GradientShader? = SkslGradient()

// A Skia shader is fixed once made, so each frame makes one; the frame before's is released, and a recorded picture
// that still draws it keeps its own reference.
private class SkslGradient : GradientShader {
    private val builder = RuntimeShaderBuilder(RuntimeEffect.makeForShader(GRADIENT_SKSL))
    private var last: org.jetbrains.skia.Shader? = null
    override val paint = Paint().apply { skiaPaint.isDither = false }

    override fun shader(backdrop: Backdrop): Shader {
        with(backdrop) {
            builder.uniform("top", top.red, top.green, top.blue, top.alpha)
            builder.uniform("bottom", bottom.red, bottom.green, bottom.blue, bottom.alpha)
            builder.uniform("start", start.x, start.y)
            builder.uniform("end", end.x, end.y)
            builder.uniform("haze", haze.red, haze.green, haze.blue, haze.alpha)
            builder.uniform("hazeCenter", hazeCenter.x, hazeCenter.y)
            builder.uniform("hazeRadius", hazeRadius)
            builder.uniform("keepBlack", if (keepBlack) 1f else 0f)
        }
        last?.close()
        return builder.makeShader().also { last = it }.asComposeShader()
    }
}
