package com.vabugeode.app.ui.components

import android.content.Context
import android.opengl.GLES20.*
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.util.Log
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

internal data class PolimerOrbit(val yaw: Float = 25f, val pitch: Float = 12f) {
    val viewName: String get() {
        val heading = (yaw % 360f + 360f) % 360f
        return when {
            pitch > 60f -> "Вид сверху"
            pitch <= -55f -> "Вид снизу"
            heading < 40f || heading >= 320f -> "Вид спереди"
            heading < 135f -> "Вид слева"
            heading < 225f -> "Вид сзади"
            else -> "Вид справа"
        }
    }
}

internal data class ModelFrame(
    val orbit: PolimerOrbit,
    val reveal: Float,
    val boot: Float,
    val power: Float,
    val found: Float,
)

internal class PolimerSurface(
    context: Context,
    onUnavailable: () -> Unit,
) : GLSurfaceView(context) {
    private val scene = PolimerRenderer(context) { post { onUnavailable() } }

    init {
        setEGLContextClientVersion(2)
        setEGLConfigChooser(8, 8, 8, 0, 16, 0)
        preserveEGLContextOnPause = true
        setRenderer(scene)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun drift(phase: Float) {
        scene.phase = phase
        requestRender()
    }

    fun display(frame: ModelFrame) {
        scene.frame = frame
        requestRender()
    }
}

private class PolimerRenderer(
    context: Context,
    private val onUnavailable: () -> Unit,
) : GLSurfaceView.Renderer {
    private val assets = context.assets
    private var batches = emptyList<MeshBatch>()
    private var program = 0
    private val rotation = FloatArray(16)
    private var width = 1
    private var height = 1
    private var positionAttribute = 0
    private var normalAttribute = 0
    private var rotationUniform = 0
    private var extentUniform = 0
    private var colorUniform = 0
    private var finishUniform = 0
    private var backdropUniform = 0
    private var shadowUniform = 0
    private var backdropVbo = 0
    private var revealUniform = 0
    private var glassUniform = 0
    private var powerUniform = 0
    private var foundUniform = 0
    private var hardwareUniform = 0
    private var phaseUniform = 0
    private var guideUniform = 0
    @Volatile var phase = 0f
    @Volatile var frame = ModelFrame(PolimerOrbit(), 0f, 0f, 0f, 0f)

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        glClearColor(6f / 255, 10f / 255, 18f / 255, 1f)
        glEnable(GL_DEPTH_TEST)
        glEnable(GL_CULL_FACE)
        try {
            program = makeProgram()
            positionAttribute = glGetAttribLocation(program, "aPosition")
            normalAttribute = glGetAttribLocation(program, "aNormal")
            rotationUniform = glGetUniformLocation(program, "uRotation")
            extentUniform = glGetUniformLocation(program, "uExtent")
            colorUniform = glGetUniformLocation(program, "uColor")
            finishUniform = glGetUniformLocation(program, "uFinish")
            backdropUniform = glGetUniformLocation(program, "uBackdrop")
            shadowUniform = glGetUniformLocation(program, "uShadowY")
            revealUniform = glGetUniformLocation(program, "uReveal")
            glassUniform = glGetUniformLocation(program, "uGlass")
            powerUniform = glGetUniformLocation(program, "uPower")
            foundUniform = glGetUniformLocation(program, "uFound")
            hardwareUniform = glGetUniformLocation(program, "uHardware")
            phaseUniform = glGetUniformLocation(program, "uPhase")
            guideUniform = glGetUniformLocation(program, "uGuide")
            backdropVbo = loadBackdrop()
            batches = loadMesh()
        } catch (e: Exception) {
            program = 0
            batches = emptyList()
            Log.w("Polimer3D", "Model preview unavailable", e)
            onUnavailable()
        }
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        width = w.coerceAtLeast(1)
        height = h.coerceAtLeast(1)
        glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
        if (program == 0) return
        val shot = frame
        val scale = modelCamera(rotation, width, height, shot)
        glUseProgram(program)
        glUniform1f(powerUniform, shot.power)
        glUniform1f(foundUniform, shot.found)
        glUniform1f(revealUniform, shot.reveal)
        glUniform1f(phaseUniform, phase)
        glUniform1f(guideUniform, shot.reveal)
        glUniformMatrix4fv(rotationUniform, 1, false, rotation, 0)
        glUniform2f(extentUniform, width / (2 * scale), height / (2 * scale))
        glEnableVertexAttribArray(positionAttribute)
        val pitch = Math.toRadians(shot.orbit.pitch.toDouble())
        val shadowY = (-0.83 * abs(cos(pitch)) - 0.41 * abs(sin(pitch))).toFloat()
        glUniform1f(shadowUniform, shadowY)
        glUniform1i(backdropUniform, 1)
        glDisableVertexAttribArray(normalAttribute)
        glBindBuffer(GL_ARRAY_BUFFER, backdropVbo)
        glVertexAttribPointer(positionAttribute, 3, GL_FLOAT, false, 0, 0)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)

        glUniform1i(backdropUniform, 0)
        glEnableVertexAttribArray(normalAttribute)
        for ((index, batch) in batches.withIndex()) {
            // lcd_glass is the third material in export_polimer_mesh.py.
            glUniform1i(hardwareUniform, if (index == 5) 1 else 0)
            glUniform1i(glassUniform, if (index == 2) 1 else 0)
            glUniform3fv(colorUniform, 1, batch.material, 0)
            glUniform2fv(finishUniform, 1, batch.material, 3)
            glBindBuffer(GL_ARRAY_BUFFER, batch.vbo)
            glVertexAttribPointer(positionAttribute, 3, GL_FLOAT, false, BYTES_PER_VERTEX, 0)
            glVertexAttribPointer(normalAttribute, 3, GL_FLOAT, false, BYTES_PER_VERTEX, 3 * Float.SIZE_BYTES)
            glDrawArrays(GL_TRIANGLES, 0, batch.vertices)
        }
    }

    private fun loadBackdrop(): Int {
        val corners = floatArrayOf(-1f, -1f, 0f, 1f, -1f, 0f, -1f, 1f, 0f, 1f, 1f, 0f)
        val data = ByteBuffer.allocateDirect(corners.size * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(corners); flip() }
        val buffers = IntArray(1)
        glGenBuffers(1, buffers, 0)
        glBindBuffer(GL_ARRAY_BUFFER, buffers[0])
        glBufferData(GL_ARRAY_BUFFER, corners.size * Float.SIZE_BYTES, data, GL_STATIC_DRAW)
        return buffers[0]
    }

    private fun loadMesh(): List<MeshBatch> {
        val mesh = GZIPInputStream(assets.open("polimer/model.plm")).use { it.readBytes() }
        val input = ByteBuffer.wrap(mesh).order(ByteOrder.LITTLE_ENDIAN)
        val header = ByteArray(4).also { input.get(it) }
        check(header.contentEquals("PLM1".encodeToByteArray()))
        val batchCount = input.int
        check(batchCount in 1..16)
        val buffers = IntArray(batchCount)
        glGenBuffers(batchCount, buffers, 0)
        return List(batchCount) { index ->
            val material = FloatArray(5) { input.float }
            val vertices = input.int
            check(vertices > 0 && vertices % 3 == 0 && vertices <= input.remaining() / BYTES_PER_VERTEX)
            val bytes = vertices * BYTES_PER_VERTEX
            val window = input.slice().apply { limit(bytes) }
            val data = ByteBuffer.allocateDirect(bytes).apply { put(window); flip() }
            input.position(input.position() + bytes)
            glBindBuffer(GL_ARRAY_BUFFER, buffers[index])
            glBufferData(GL_ARRAY_BUFFER, bytes, data, GL_STATIC_DRAW)
            check(glGetError() == GL_NO_ERROR)
            MeshBatch(buffers[index], vertices, material)
        }
    }

    private fun makeProgram(): Int {
        val vertex = compileShader(GL_VERTEX_SHADER, "model.vert")
        val fragment = compileShader(GL_FRAGMENT_SHADER, "model.frag")
        val result = glCreateProgram()
        glAttachShader(result, vertex)
        glAttachShader(result, fragment)
        glLinkProgram(result)
        glDeleteShader(vertex)
        glDeleteShader(fragment)
        val status = IntArray(1)
        glGetProgramiv(result, GL_LINK_STATUS, status, 0)
        check(status[0] == GL_TRUE) { glGetProgramInfoLog(result) }
        return result
    }

    private fun compileShader(type: Int, file: String): Int {
        val source = assets.open("polimer/$file").bufferedReader().use { it.readText() }
        val shader = glCreateShader(type)
        glShaderSource(shader, source)
        glCompileShader(shader)
        val status = IntArray(1)
        glGetShaderiv(shader, GL_COMPILE_STATUS, status, 0)
        check(status[0] == GL_TRUE) { glGetShaderInfoLog(shader) }
        return shader
    }

    private data class MeshBatch(val vbo: Int, val vertices: Int, val material: FloatArray)

    private companion object {
        const val BYTES_PER_VERTEX = 6 * Float.SIZE_BYTES
    }
}

// Common orthographic projection for the mesh and the LCD layer drawn by Compose.
internal fun modelCamera(rotation: FloatArray, width: Int, height: Int, frame: ModelFrame): Float {
    val enter = (1f - frame.reveal) * (1f - frame.reveal) * (1f - frame.reveal)
    val t = (frame.boot / .36f).coerceIn(0f, 1f)
    val turn = t * t * (3f - 2f * t)
    Matrix.setRotateM(rotation, 0, (-10f + 8f * enter) * (1f - turn), 0f, 0f, 1f)
    Matrix.rotateM(rotation, 0, (frame.orbit.pitch + 9f * enter) * (1f - turn), 1f, 0f, 0f)
    Matrix.rotateM(rotation, 0, (frame.orbit.yaw + 34f * enter) * (1f - turn), 0f, 1f, 0f)
    return minOf(width * .66f, height * .48f) * (1f - .1f * enter + .095f * turn)
}
