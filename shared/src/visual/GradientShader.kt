package org.meshtastic.aether.visual

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shader

/**
 * The background's two-color gradient with its own dither, as one runtime shader: AGSL on Android 13 and up, SkSL
 * through Skia elsewhere. A GPU that ignores Skia's dither flag (a Mali-G31 TV does) bands a dark gradient, and a
 * dither tile laid over it costs a second full-screen pass and lights a true-black look's black pixels.
 */
internal interface GradientShader {
    /** The shader for a gradient from [top] at [start] to [bottom] at [end]; [keepBlack] leaves black pixels off. */
    fun shader(top: Color, bottom: Color, start: Offset, end: Offset, keepBlack: Boolean): Shader
}

/** The dithered gradient, or null where no runtime shader can run and the renderer falls back to its dither tile. */
internal expect fun ditheredGradient(): GradientShader?

/**
 * The gradient in AGSL, which Skia's SkSL also reads. The noise is interleaved gradient noise, two samples summed into
 * a triangle of one code value either way, which breaks a band without a visible grain. [keepBlack] fades the noise
 * out over the darkest few code values so an OLED's black stays off.
 */
internal const val GRADIENT_SKSL = """
uniform float4 top;
uniform float4 bottom;
uniform float2 start;
uniform float2 end;
uniform float keepBlack;

float ign(float2 p) {
    return fract(52.9829189 * fract(dot(p, float2(0.06711056, 0.00583715))));
}

half4 main(float2 p) {
    float2 d = end - start;
    float t = clamp(dot(p - start, d) / max(dot(d, d), 1.0), 0.0, 1.0);
    float4 c = mix(top, bottom, t);
    float n = (ign(p) + ign(p + float2(5.588238, 3.316)) - 1.0) / 255.0;
    float lit = max(c.r, max(c.g, c.b));
    n *= mix(1.0, smoothstep(0.0, 3.0 / 255.0, lit), keepBlack);
    return half4(clamp(c.rgb + n, 0.0, 1.0) * c.a, c.a);
}
"""
