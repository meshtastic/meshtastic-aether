package org.meshtastic.aether

/** The GL ES 3 shaders of the phone AR view. */
internal object ArShaders {
    const val CAMERA_VS = """#version 300 es
in vec2 aPos;
in vec2 aUv;
out vec2 vUv;
void main() {
  gl_Position = vec4(aPos, 0.0, 1.0);
  vUv = aUv;
}"""
    const val CAMERA_FS = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision mediump float;
uniform samplerExternalOES uTex;
uniform float uDim;
in vec2 vUv;
out vec4 color;
void main() {
  color = vec4(texture(uTex, vUv).rgb * uDim, 1.0);
}"""

    // The sprite and line shaders are webApp/resources/spatial.js's, with the anchor already in uView and no drop.
    const val SPRITE_VS = """#version 300 es
uniform mat4 uProj;
uniform mat4 uView;
in vec2 aCorner;
in vec4 aPlace;
in vec4 aColor;
in float aCrisp;
out vec2 vCorner;
out vec4 vColor;
out float vCrisp;
void main() {
  vec4 eye = uView * vec4(aPlace.xyz, 1.0);
  eye.xy += aCorner * aPlace.w;
  gl_Position = uProj * eye;
  vCorner = aCorner;
  vColor = aColor;
  vCrisp = aCrisp;
}"""
    const val SPRITE_FS = """#version 300 es
precision mediump float;
in vec2 vCorner;
in vec4 vColor;
in float vCrisp;
out vec4 color;
void main() {
  float r = length(vCorner);
  float halo = max(0.0, 1.0 - r);
  float disc = 1.0 - smoothstep(0.8, 1.0, r);
  float a = vColor.a * mix(halo, disc, vCrisp);
  color = vec4(vColor.rgb * a, a);
}"""
    const val LINE_VS = """#version 300 es
uniform mat4 uProj;
uniform mat4 uView;
in vec3 aPlace;
in vec4 aColor;
out vec4 vColor;
void main() {
  gl_Position = uProj * uView * vec4(aPlace, 1.0);
  vColor = aColor;
}"""
    const val LINE_FS = """#version 300 es
precision mediump float;
in vec4 vColor;
out vec4 color;
void main() {
  color = vec4(vColor.rgb * vColor.a, vColor.a);
}"""
    const val RING_VS = """#version 300 es
uniform mat4 uProj;
uniform mat4 uView;
in vec2 aCorner;
in vec4 aPlace;
in float aWidth;
in vec4 aColor;
in float aDashes;
out vec2 vMeters;
out float vRadius;
out float vWidth;
out vec4 vColor;
out float vDashes;
void main() {
  float extent = aPlace.w + aWidth;
  vec4 eye = uView * vec4(aPlace.xyz, 1.0);
  eye.xy += aCorner * extent;
  gl_Position = uProj * eye;
  vMeters = aCorner * extent;
  vRadius = aPlace.w;
  vWidth = aWidth;
  vColor = aColor;
  vDashes = aDashes;
}"""
    const val RING_FS = """#version 300 es
precision highp float;
in vec2 vMeters;
in float vRadius;
in float vWidth;
in vec4 vColor;
in float vDashes;
out vec4 color;
void main() {
  float d = length(vMeters);
  float pixel = max(fwidth(d), 1e-6);
  float x = d - vRadius;
  float band = 0.5 * vWidth;
  float cover = clamp((min(x + 0.5 * pixel, band) - max(x - 0.5 * pixel, -band)) / pixel, 0.0, 1.0);
  if (vDashes > 0.5 && fract((atan(vMeters.y, vMeters.x) / 6.2831853 + 0.5) * vDashes) > 0.5) cover = 0.0;
  float a = vColor.a * cover;
  color = vec4(vColor.rgb * a, a);
}"""
}
