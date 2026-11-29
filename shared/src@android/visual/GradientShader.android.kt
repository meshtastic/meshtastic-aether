package org.meshtastic.aether.visual

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.nativePaint

internal actual fun ditheredGradient(): GradientShader? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) AgslGradient() else null

// One shader for the app's life: a paint holding it picks up new uniforms at its next draw.
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class AgslGradient : GradientShader {
    private val shader = RuntimeShader(GRADIENT_SKSL)
    override val paint = Paint().apply { nativePaint.isDither = false }

    override fun shader(backdrop: Backdrop): Shader {
        with(backdrop) {
            shader.setFloatUniform("top", top.red, top.green, top.blue, top.alpha)
            shader.setFloatUniform("bottom", bottom.red, bottom.green, bottom.blue, bottom.alpha)
            shader.setFloatUniform("start", start.x, start.y)
            shader.setFloatUniform("end", end.x, end.y)
            shader.setFloatUniform("haze", haze.red, haze.green, haze.blue, haze.alpha)
            shader.setFloatUniform("hazeCenter", hazeCenter.x, hazeCenter.y)
            shader.setFloatUniform("hazeRadius", hazeRadius)
            shader.setFloatUniform("keepBlack", if (keepBlack) 1f else 0f)
        }
        return shader
    }
}
