package org.meshtastic.aether.visual

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shader

/**
 * The background's two-color gradient with its own dither, as one runtime shader: AGSL on Android 13 and up, SkSL
 * through Skia elsewhere. A GPU that ignores Skia's dither flag (a Mali-G31 TV does) bands a dark gradient, and a
 * dither tile laid over it costs a second full-screen pass and lights a true-black level's black pixels.
 */
internal interface GradientShader {
    /**
     * The paint to draw the shader with. Its own dither is off: the shader brings its own, and the platform's ordered
     * dither over a gradient whose colors breathe every frame flickers a true-black level by one code value.
     */
    val paint: Paint

    /** The shader that paints [backdrop]. */
    fun shader(backdrop: Backdrop): Shader
}

/**
 * What the background shader paints: a gradient from [top] at [start] to [bottom] at [end], under a [haze] that fades
 * from its color at [hazeCenter] to nothing at [hazeRadius]. [keepBlack] draws it all without noise, so an OLED's black
 * stays off. One instance is filled each frame, so a frame allocates none.
 */
internal class Backdrop {
    var top = Color.Black
    var bottom = Color.Black
    var start = Offset.Zero
    var end = Offset.Zero
    var haze = Color.Transparent
    var hazeCenter = Offset.Zero
    var hazeRadius = 0f
    var keepBlack = false
}

/** The dithered gradient, or null where no runtime shader can run and the renderer falls back to its dither tile. */
internal expect fun ditheredGradient(): GradientShader?

/**
 * The backdrop in AGSL, which Skia's SkSL also reads. The haze is laid over the gradient as Skia's radial gradient to
 * transparent would be, interpolated premultiplied: its alpha fades to none, source over. The noise is interleaved
 * gradient noise, two samples summed into a triangle of one code value either way, which breaks a band without a
 * visible grain. [Backdrop.keepBlack] turns the noise off: near black, any noise lights pixels an OLED would otherwise
 * leave off. The haze is in the shader, not drawn after it, because Android dithers its own gradients, which lit the
 * true-black level's black pixels too.
 */
internal const val GRADIENT_SKSL = """
uniform float4 top;
uniform float4 bottom;
uniform float2 start;
uniform float2 end;
uniform float4 haze;
uniform float2 hazeCenter;
uniform float hazeRadius;
uniform float keepBlack;

float ign(float2 p) {
    return fract(52.9829189 * fract(dot(p, float2(0.06711056, 0.00583715))));
}

half4 main(float2 p) {
    float2 d = end - start;
    float t = clamp(dot(p - start, d) / max(dot(d, d), 1.0), 0.0, 1.0);
    float4 c = mix(top, bottom, t);
    float h = clamp(length(p - hazeCenter) / max(hazeRadius, 1.0), 0.0, 1.0);
    float a = haze.a * (1.0 - h);
    c.rgb = c.rgb * (1.0 - a) + haze.rgb * a;
    float n = (ign(p) + ign(p + float2(5.588238, 3.316)) - 1.0) / 255.0;
    n *= 1.0 - keepBlack;
    return half4(clamp(c.rgb + n, 0.0, 1.0) * c.a, c.a);
}
"""
