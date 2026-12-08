package org.meshtastic.aether

import android.opengl.GLES11Ext
import android.opengl.GLES30
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.ar.core.Session
import org.meshtastic.aether.visual.SpatialFrame
import java.nio.FloatBuffer

/** Floats in a vertex of two or three or four components, and the vertices of a quad drawn as a strip. */
private const val VEC2 = 2
private const val VEC3 = 3
private const val VEC4 = 4
private const val QUAD_VERTICES = 4

/** The cloud draws sprites, lines and rings; their buffers and one buffer of quad corners are generated together. */
private const val CLOUD_LAYERS = 3
private const val BUFFER_COUNT = CLOUD_LAYERS + 1

private val QUAD = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)

private class Attrib(val name: String, val size: Int, val offset: Int, val divisor: Int = 0)

/** One drawn layer of the cloud: its program, vertex array, instance buffer and the two matrix uniforms. */
private class Layer(val prog: Int, val vao: Int, val buf: Int) {
    val view = GLES30.glGetUniformLocation(prog, "uView")
    val proj = GLES30.glGetUniformLocation(prog, "uProj")
}

private fun Layer.bind(proj: FloatArray, viewModel: FloatArray) {
    GLES30.glUseProgram(prog)
    GLES30.glUniformMatrix4fv(this.proj, 1, false, proj, 0)
    GLES30.glUniformMatrix4fv(view, 1, false, viewModel, 0)
    GLES30.glBindVertexArray(vao)
}

private fun Layer.upload(data: FloatBuffer) {
    GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buf)
    GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.limit() * Float.SIZE_BYTES, data, GLES30.GL_DYNAMIC_DRAW)
}

/** Enables [attribs] of [prog] over the bound buffer, whose vertices are [stride] floats apart. */
private fun bindAttributes(prog: Int, stride: Int, vararg attribs: Attrib) {
    for (attrib in attribs) {
        val at = GLES30.glGetAttribLocation(prog, attrib.name)
        GLES30.glEnableVertexAttribArray(at)
        GLES30.glVertexAttribPointer(
            at,
            attrib.size,
            GLES30.GL_FLOAT,
            false,
            stride * Float.SIZE_BYTES,
            attrib.offset * Float.SIZE_BYTES,
        )
        GLES30.glVertexAttribDivisor(at, attrib.divisor)
    }
}

private fun compile(type: Int, source: String): Int {
    val shader = GLES30.glCreateShader(type)
    GLES30.glShaderSource(shader, source)
    GLES30.glCompileShader(shader)
    val ok = IntArray(1)
    GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, ok, 0)
    if (ok[0] == 0) {
        val info = GLES30.glGetShaderInfoLog(shader)
        GLES30.glDeleteShader(shader)
        error("phonear shader: $info")
    }
    return shader
}

private fun program(vs: String, fs: String): Int {
    val vertex = compile(GLES30.GL_VERTEX_SHADER, vs)
    val fragment = try {
        compile(GLES30.GL_FRAGMENT_SHADER, fs)
    } catch (e: IllegalStateException) {
        GLES30.glDeleteShader(vertex)
        throw e
    }
    val shaders = listOf(vertex, fragment)
    val p = GLES30.glCreateProgram()
    for (s in shaders) GLES30.glAttachShader(p, s)
    GLES30.glLinkProgram(p)
    for (s in shaders) {
        GLES30.glDetachShader(p, s)
        GLES30.glDeleteShader(s)
    }
    val ok = IntArray(1)
    GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
    if (ok[0] == 0) {
        val info = GLES30.glGetProgramInfoLog(p)
        GLES30.glDeleteProgram(p)
        error("phonear program: $info")
    }
    return p
}

/**
 * The GL side of the phone AR view, all on the GL thread: the camera image as an external texture, then the cloud's
 * sprites, lines and rings drawn additively with the WebXR view's shaders.
 */
internal class PhoneArGl(private val session: Session) {
    private val cloud = ArCloud()
    private val quad = directFloats(QUAD.size).apply { put(QUAD).flip() }
    private val quadUv = directFloats(QUAD.size)
    private var cameraTexture = 0
    private var cameraProg = 0
    private var cameraPos = 0
    private var cameraUv = 0
    private var cameraDim = 0
    private lateinit var sprites: Layer
    private lateinit var lines: Layer
    private lateinit var rings: Layer

    /** Creates the GL objects; throws [IllegalStateException] when a shader won't compile or the program won't link. */
    fun init() {
        initCamera()
        initCloud()
    }

    /** Forgets the cloud the context drew, as a new context holds none of its buffers. */
    fun resetCloud() = cloud.clear()

    /** Re-reads the camera image's texture coordinates after the display geometry changed. */
    fun updateQuad(frame: Frame) {
        quad.rewind()
        quadUv.rewind()
        frame.transformCoordinates2d(
            Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES,
            quad,
            Coordinates2d.TEXTURE_NORMALIZED,
            quadUv,
        )
        quad.rewind()
        quadUv.rewind()
    }

    /** Uploads the staged frame, unless this thread already has it. */
    fun upload(stage: ArFrameStage) {
        if (!stage.takeNew(cloud)) return
        sprites.upload(cloud.spriteData)
        lines.upload(cloud.lineData)
        rings.upload(cloud.ringData)
    }

    fun drawCamera(brightness: Float) {
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glUseProgram(cameraProg)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
        GLES30.glUniform1f(cameraDim, brightness)
        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glEnableVertexAttribArray(cameraPos)
        GLES30.glVertexAttribPointer(cameraPos, VEC2, GLES30.GL_FLOAT, false, 0, quad)
        GLES30.glEnableVertexAttribArray(cameraUv)
        GLES30.glVertexAttribPointer(cameraUv, VEC2, GLES30.GL_FLOAT, false, 0, quadUv)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, QUAD_VERTICES)
        GLES30.glDisableVertexAttribArray(cameraPos)
        GLES30.glDisableVertexAttribArray(cameraUv)
    }

    fun drawCloud(proj: FloatArray, viewModel: FloatArray) {
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
        lines.bind(proj, viewModel)
        GLES30.glDrawArrays(GLES30.GL_LINES, 0, cloud.lineCount)
        rings.bind(proj, viewModel)
        GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, QUAD_VERTICES, cloud.ringCount)
        sprites.bind(proj, viewModel)
        GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, QUAD_VERTICES, cloud.spriteCount)
        GLES30.glBindVertexArray(0)
    }

    private fun initCamera() {
        val tex = IntArray(1)
        GLES30.glGenTextures(1, tex, 0)
        cameraTexture = tex[0]
        val target = GLES11Ext.GL_TEXTURE_EXTERNAL_OES
        GLES30.glBindTexture(target, cameraTexture)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        session.setCameraTextureName(cameraTexture)
        cameraProg = program(ArShaders.CAMERA_VS, ArShaders.CAMERA_FS)
        cameraPos = GLES30.glGetAttribLocation(cameraProg, "aPos")
        cameraUv = GLES30.glGetAttribLocation(cameraProg, "aUv")
        cameraDim = GLES30.glGetUniformLocation(cameraProg, "uDim")
    }

    private fun initCloud() {
        val vaos = IntArray(CLOUD_LAYERS)
        GLES30.glGenVertexArrays(CLOUD_LAYERS, vaos, 0)
        val bufs = IntArray(BUFFER_COUNT)
        GLES30.glGenBuffers(BUFFER_COUNT, bufs, 0)
        val (spriteVao, lineVao, ringVao) = vaos
        val (cornerBuf, spriteBuf, lineBuf) = bufs
        val ringBuf = bufs.last()
        val spriteProg = program(ArShaders.SPRITE_VS, ArShaders.SPRITE_FS)
        GLES30.glBindVertexArray(spriteVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, cornerBuf)
        val corners = directFloats(QUAD.size).apply { put(QUAD).flip() }
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, QUAD.size * Float.SIZE_BYTES, corners, GLES30.GL_STATIC_DRAW)
        bindAttributes(spriteProg, VEC2, Attrib("aCorner", VEC2, 0))
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, spriteBuf)
        bindAttributes(
            spriteProg,
            SpatialFrame.SPRITE_STRIDE,
            Attrib("aPlace", VEC4, 0, 1),
            Attrib("aColor", VEC4, SpatialFrame.SPRITE_RED, 1),
            Attrib("aCrisp", 1, SpatialFrame.SPRITE_CRISP, 1),
        )
        val lineProg = program(ArShaders.LINE_VS, ArShaders.LINE_FS)
        GLES30.glBindVertexArray(lineVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, lineBuf)
        bindAttributes(
            lineProg,
            SpatialFrame.LINE_STRIDE,
            Attrib("aPlace", VEC3, 0),
            Attrib("aColor", VEC4, SpatialFrame.LINE_RED),
        )
        val ringProg = program(ArShaders.RING_VS, ArShaders.RING_FS)
        GLES30.glBindVertexArray(ringVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, cornerBuf)
        bindAttributes(ringProg, VEC2, Attrib("aCorner", VEC2, 0))
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, ringBuf)
        bindAttributes(
            ringProg,
            SpatialFrame.RING_STRIDE,
            Attrib("aPlace", VEC4, 0, 1),
            Attrib("aWidth", 1, SpatialFrame.RING_WIDTH, 1),
            Attrib("aColor", VEC4, SpatialFrame.RING_RED, 1),
            Attrib("aDashes", 1, SpatialFrame.RING_DASHES, 1),
        )
        GLES30.glBindVertexArray(0)
        sprites = Layer(spriteProg, spriteVao, spriteBuf)
        lines = Layer(lineProg, lineVao, lineBuf)
        rings = Layer(ringProg, ringVao, ringBuf)
    }
}
