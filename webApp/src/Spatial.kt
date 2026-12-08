@file:OptIn(ExperimentalWasmJsInterop::class)

package org.meshtastic.aether

import org.meshtastic.aether.synth.Listener
import org.meshtastic.aether.visual.SpatialFrame
import org.meshtastic.aether.visual.SpatialSource
import kotlin.js.ExperimentalWasmJsInterop

/** No headset or AR session can be opened here. */
internal const val SPATIAL_NONE = 0

@JsFun("(found) => window.aetherSpatial.probe(found)")
private external fun probe(found: (Int) -> Unit)

@JsFun("(mode, onFrame, onEnd, onHeading) => window.aetherSpatial.start(mode, onFrame, onEnd, onHeading)")
private external fun start(mode: Int, onFrame: () -> Boolean, onEnd: () -> Unit, onHeading: (Float) -> Unit): Boolean

@JsFun("() => window.aetherSpatial.stop()")
private external fun stop()

@JsFun("(sprites, lines, rings) => window.aetherSpatial.reserve(sprites, lines, rings)")
private external fun reserve(spriteFloats: Int, lineFloats: Int, ringFloats: Int)

@JsFun("(array, index, value) => window.aetherSpatial.put(array, index, value)")
private external fun put(array: Int, index: Int, value: Float)

@JsFun("(sprites, lineVertices, rings) => window.aetherSpatial.commit(sprites, lineVertices, rings)")
private external fun commit(sprites: Int, lineVertices: Int, rings: Int)

@JsFun("(r, g, b) => window.aetherSpatial.background(r, g, b)")
private external fun background(r: Float, g: Float, b: Float)

private const val SPRITES = 0
private const val LINES = 1
private const val RINGS = 2

/** Reports what `spatial.js` can open in this browser: [SPATIAL_NONE], or the mode to hand [enterSpatial]. */
internal fun probeSpatial(found: (Int) -> Unit) = probe(found)

/**
 * Opens the WebXR session for [mode] and feeds it [source]'s frame before each one it draws, until the source closes;
 * call from a click.
 */
internal fun enterSpatial(mode: Int, source: SpatialSource) {
    // The frame check is a fallback: a browser stops XR frames while system UI covers the session, so closing the
    // source ends the session directly, and the session's end releases the source.
    // The viewer's heading turns the music with the room; a closed session leaves it facing north again.
    val accepted = start(
        mode,
        onFrame = { !source.closed && push(source.frame()) },
        onEnd = {
            Listener.heading = Float.NaN
            source.close()
        },
        onHeading = { Listener.heading = it },
    )
    // A press while a session is open or opening is turned away: release its source without stopping that session.
    if (accepted) source.whenClosed(::stop) else source.close()
}

private fun push(frame: SpatialFrame): Boolean {
    val spriteFloats = frame.spriteCount * SpatialFrame.SPRITE_STRIDE
    val lineFloats = frame.lineVertexCount * SpatialFrame.LINE_STRIDE
    val ringFloats = frame.ringCount * SpatialFrame.RING_STRIDE
    reserve(frame.sprites.size, frame.lines.size, frame.rings.size)
    val sprites = frame.sprites
    for (i in 0 until spriteFloats) put(SPRITES, i, sprites[i])
    val lines = frame.lines
    for (i in 0 until lineFloats) put(LINES, i, lines[i])
    val rings = frame.rings
    for (i in 0 until ringFloats) put(RINGS, i, rings[i])
    val bg = frame.background
    background(bg[0], bg[1], bg[2])
    commit(frame.spriteCount, frame.lineVertexCount, frame.ringCount)
    return true
}
