package com.photo3d.app.render

import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import com.photo3d.app.mesh.Mesh
import com.photo3d.app.sculpt.SculptEngine
import com.photo3d.app.sculpt.SculptTool
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.IntBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.max
import kotlin.math.tan

internal class SceneRenderer : GLSurfaceView.Renderer {

    @Volatile var spin = 0.55f
    @Volatile var material: MaterialPreset = Materials[0]
    @Volatile var tool: SculptTool = SculptTool.ORBIT
    @Volatile var brushRadiusPx = 44f * 2.5f
    @Volatile var strength = 0.6f
    @Volatile var invert = false
    @Volatile var wireframe = false
    @Volatile var measureMode = false
    @Volatile var onMeasure: ((FloatArray) -> Unit)? = null

    val sculpt = SculptEngine()

    var program = 0
    var bgProgram = 0
    var uMvp = 0
    var uRot = 0
    var uOffset = 0
    var uEye = 0
    var uBase = 0
    var uRough = 0
    var uMetal = 0
    var uNoise = 0
    var uUseColor = 0
    var uBgRes = 0

    var vao = 0
    var bgVao = 0
    var vbo = 0
    var ibo = 0
    var colorVbo = 0
    var wireIbo = 0
    var wireCount = 0
    var hasColors = false

    var mesh: Mesh? = null
    var original: FloatArray? = null
    val undoStack = ArrayDeque<FloatArray>()
    var lastUndoTime = 0L
    var center = floatArrayOf(0f, 0f, 0f)
    var indexCount = 0

    var surfaceWidth = 1
    var surfaceHeight = 1

    var yaw = -0.5f
    var pitch = 0.12f
    var zoom = 1f
    var lastFrameNanos = 0L

    var captureCallback: ((Bitmap) -> Unit)? = null
    var orthoView = -1
    var orthoCallback: ((Bitmap) -> Unit)? = null

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glDisable(GLES30.GL_CULL_FACE)

        vao = 0; bgVao = 0; vbo = 0; ibo = 0
        val ids = IntArray(1)
        GLES30.glGenVertexArrays(1, ids, 0)
        vao = ids[0]
        GLES30.glGenVertexArrays(1, ids, 0)
        bgVao = ids[0]

        program = buildProgram(GlShaders.VERTEX_SHADER, GlShaders.FRAGMENT_SHADER)
        uMvp = GLES30.glGetUniformLocation(program, "uMvp")
        uRot = GLES30.glGetUniformLocation(program, "uRot")
        uOffset = GLES30.glGetUniformLocation(program, "uOffset")
        uEye = GLES30.glGetUniformLocation(program, "uEye")
        uBase = GLES30.glGetUniformLocation(program, "uBase")
        uRough = GLES30.glGetUniformLocation(program, "uRough")
        uMetal = GLES30.glGetUniformLocation(program, "uMetal")
        uNoise = GLES30.glGetUniformLocation(program, "uNoise")
        uUseColor = GLES30.glGetUniformLocation(program, "uUseColor")

        bgProgram = buildProgram(GlShaders.BG_VERTEX_SHADER, GlShaders.BG_FRAGMENT_SHADER)
        uBgRes = GLES30.glGetUniformLocation(bgProgram, "uRes")

        mesh?.let { upload(it) }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfaceWidth = max(1, width)
        surfaceHeight = max(1, height)
        GLES30.glViewport(0, 0, surfaceWidth, surfaceHeight)
    }

    fun setMesh(value: Mesh?, keepHistory: Boolean) {
        mesh = value
        if (value == null) {
            original = null
            undoStack.clear()
            zoom = 1f
            yaw = -0.5f
            pitch = 0.12f
            return
        }
        if (!keepHistory) {
            original = value.positions.copyOf()
            undoStack.clear()
            sculpt.prepare(value)
        } else {
            sculpt.prepare(value)
        }
        val b = value.bounds()
        center = floatArrayOf((b[0] + b[3]) / 2f, (b[1] + b[4]) / 2f, (b[2] + b[5]) / 2f)
        if (program != 0) upload(value)
    }

    fun upload(value: Mesh) {
        val interleaved = value.interleaved()
        val vertexBuffer = ByteBuffer.allocateDirect(interleaved.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        vertexBuffer.put(interleaved).position(0)

        val ids = IntArray(1)
        if (vbo != 0) GLES30.glDeleteBuffers(1, intArrayOf(vbo), 0)
        GLES30.glGenBuffers(1, ids, 0)
        vbo = ids[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER,
            interleaved.size * 4,
            vertexBuffer,
            GLES30.GL_DYNAMIC_DRAW,
        )

        val indexBuffer = ByteBuffer.allocateDirect(value.indices.size * 4)
            .order(ByteOrder.nativeOrder()).asIntBuffer()
        indexBuffer.put(value.indices).position(0)
        if (ibo != 0) GLES30.glDeleteBuffers(1, intArrayOf(ibo), 0)
        GLES30.glGenBuffers(1, ids, 0)
        ibo = ids[0]
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ibo)
        GLES30.glBufferData(
            GLES30.GL_ELEMENT_ARRAY_BUFFER,
            value.indices.size * 4,
            indexBuffer,
            GLES30.GL_STATIC_DRAW,
        )

        GLES30.glBindVertexArray(vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        val stride = 6 * 4
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, stride, 12)

        // Vertex colours: the mesh colours, or white when the mesh has none.
        val count = value.vertexCount
        val colorArray = value.colors?.takeIf { it.size >= count * 3 }?.copyOf(count * 3)
            ?: FloatArray(count * 3) { 1f }
        hasColors = value.colors != null && value.colors!!.size >= count * 3
        val colorBuffer = ByteBuffer.allocateDirect(colorArray.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        colorBuffer.put(colorArray).position(0)
        if (colorVbo != 0) GLES30.glDeleteBuffers(1, intArrayOf(colorVbo), 0)
        GLES30.glGenBuffers(1, ids, 0)
        colorVbo = ids[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, colorVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, colorArray.size * 4, colorBuffer, GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 3, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)

        // Wireframe edges: every triangle edge once.
        val edges = LinkedHashSet<Long>()
        val idx = value.indices
        var e = 0
        while (e + 2 < idx.size) {
            val a = idx[e]; val b = idx[e + 1]; val c = idx[e + 2]
            edges.add(edgeKey(a, b)); edges.add(edgeKey(b, c)); edges.add(edgeKey(c, a))
            e += 3
        }
        val wire = IntArray(edges.size * 2)
        var w = 0
        for (key in edges) {
            wire[w++] = (key ushr 32).toInt()
            wire[w++] = (key and 0xffffffffL).toInt()
        }
        wireCount = wire.size
        val wireBuffer = ByteBuffer.allocateDirect(wire.size * 4)
            .order(ByteOrder.nativeOrder()).asIntBuffer()
        wireBuffer.put(wire).position(0)
        if (wireIbo != 0) GLES30.glDeleteBuffers(1, intArrayOf(wireIbo), 0)
        GLES30.glGenBuffers(1, ids, 0)
        wireIbo = ids[0]
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, wireIbo)
        if (wire.isNotEmpty()) {
            GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, wire.size * 4, wireBuffer, GLES30.GL_STATIC_DRAW)
        }

        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ibo)
        GLES30.glBindVertexArray(0)
        indexCount = value.indices.size
    }

    fun edgeKey(a: Int, b: Int): Long {
        val lo = minOf(a, b).toLong()
        val hi = maxOf(a, b).toLong()
        return (lo shl 32) or (hi and 0xffffffffL)
    }

    fun rotate(dYaw: Float, dPitch: Float) {
        yaw += dYaw
        pitch += dPitch
        // Keep the angles small; the rotation matrices are periodic anyway.
        if (yaw > 6.2831855f * 2f) yaw -= 6.2831855f * 2f
        if (yaw < -6.2831855f * 2f) yaw += 6.2831855f * 2f
        if (pitch > 6.2831855f * 2f) pitch -= 6.2831855f * 2f
        if (pitch < -6.2831855f * 2f) pitch += 6.2831855f * 2f
    }

    fun zoomBy(factor: Float) {
        zoom = (zoom * factor).coerceIn(0.25f, 4.0f)
    }

    fun resetView() {
        yaw = -0.5f
        pitch = 0.12f
        zoom = 1f
    }

    fun requestCapture(callback: (Bitmap) -> Unit) {
        captureCallback = callback
    }

    fun requestOrtho(view: Int, callback: (Bitmap) -> Unit) {
        orthoView = view
        orthoCallback = callback
    }

    // ------------------------------------------------------------ sculpt

    fun cameraDistance(): Float {
        val aspect = surfaceWidth.toFloat() / surfaceHeight.toFloat()
        val tanHalf = tan(GlShaders.FOV_DEG * Math.PI.toFloat() / 360f)
        val fitV = 0.70f / tanHalf
        val fitH = 0.70f / (tanHalf * max(0.35f, aspect))
        return max(fitV, fitH) * 1.10f * zoom
    }

    fun rotationMatrix(): FloatArray =
        Mat4.multiply(Mat4.rotationY(yaw), Mat4.rotationX(pitch))

    fun sculptAt(px: Float, py: Float) {
        val m = mesh ?: return
        if (!tool.editsMesh) return
        val dist = cameraDistance()
        val aspect = surfaceWidth.toFloat() / surfaceHeight.toFloat()
        val tanHalf = tan(GlShaders.FOV_DEG * Math.PI.toFloat() / 360f)
        val nx = (px / surfaceWidth) * 2f - 1f
        val ny = 1f - (py / surfaceHeight) * 2f
        // Ray in world space: the camera sits on +Z looking at the origin.
        val dirWorld = Ortho.normalize(floatArrayOf(nx * aspect * tanHalf, ny * tanHalf, -1f))
        val eye = floatArrayOf(0f, 0f, dist)
        val rot = rotationMatrix()
        // World = R * local - center  =>  local = R^T * (world + center)
        val originLocal = Ortho.transposeMul(rot, eye[0] + center[0], eye[1] + center[1], eye[2] + center[2])
        val dirLocal = Ortho.normalize(Ortho.transposeMul(rot, dirWorld[0], dirWorld[1], dirWorld[2]))
        val hit = sculpt.raycast(m, originLocal, dirLocal) ?: return
        val radiusLocal = (brushRadiusPx / (surfaceHeight * 0.5f)) * dist * tanHalf
        val changed = sculpt.apply(m, tool, hit, radiusLocal.coerceIn(0.01f, 0.5f), strength, invert)
        if (changed) {
            val now = System.nanoTime()
            if (now - lastUndoTime > 600_000_000L) {
                if (undoStack.size >= 8) undoStack.removeFirst()
                undoStack.addLast(m.positions.copyOf())
                lastUndoTime = now
            }
            upload(m)
        }
    }

    /** Raycast one tap and report the hit point in mesh local coordinates. */
    fun measureAt(px: Float, py: Float) {
        val m = mesh ?: return
        val cb = onMeasure ?: return
        val dist = cameraDistance()
        val aspect = surfaceWidth.toFloat() / surfaceHeight.toFloat()
        val tanHalf = tan(GlShaders.FOV_DEG * Math.PI.toFloat() / 360f)
        val nx = (px / surfaceWidth) * 2f - 1f
        val ny = 1f - (py / surfaceHeight) * 2f
        val dirWorld = Ortho.normalize(floatArrayOf(nx * aspect * tanHalf, ny * tanHalf, -1f))
        val eye = floatArrayOf(0f, 0f, dist)
        val rot = rotationMatrix()
        val originLocal = Ortho.transposeMul(rot, eye[0] + center[0], eye[1] + center[1], eye[2] + center[2])
        val dirLocal = Ortho.normalize(Ortho.transposeMul(rot, dirWorld[0], dirWorld[1], dirWorld[2]))
        val hit = sculpt.raycast(m, originLocal, dirLocal) ?: return
        cb(hit.point)
    }

    fun undo() {
        val m = mesh ?: return
        val prev = undoStack.removeLastOrNull() ?: return
        System.arraycopy(prev, 0, m.positions, 0, prev.size)
        m.computeNormals()
        upload(m)
    }

    fun resetSculpt() {
        val m = mesh ?: return
        val orig = original ?: return
        if (orig.size != m.positions.size) return
        System.arraycopy(orig, 0, m.positions, 0, orig.size)
        m.computeNormals()
        undoStack.clear()
        upload(m)
    }
    override fun onDrawFrame(gl: GL10?) {
        drawScene(gl)
    }
}

internal fun SceneRenderer.drawScene(gl: GL10?) {
        // Blueprint capture: white background and an orthographic camera.
        val viewJob = orthoView
        if (viewJob >= 0) {
            orthoView = -1
            renderOrtho(viewJob)
            return
        }

        GLES30.glClearColor(0.043f, 0.048f, 0.059f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glUseProgram(bgProgram)
        GLES30.glUniform2f(uBgRes, surfaceWidth.toFloat(), surfaceHeight.toFloat())
        GLES30.glBindVertexArray(bgVao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        GLES30.glBindVertexArray(0)

        val model = mesh ?: return
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)

        val now = System.nanoTime()
        val dt = if (lastFrameNanos == 0L) 0f else ((now - lastFrameNanos) / 1_000_000_000.0).toFloat()
        lastFrameNanos = now
        if (spin > 0.01f) yaw += dt * spin * 1.35f

        val aspect = surfaceWidth.toFloat() / surfaceHeight.toFloat()
        val dist = cameraDistance()
        val eye = floatArrayOf(0f, 0f, dist)
        val proj = Mat4.perspective(GlShaders.FOV_DEG, aspect, 0.05f, 60f)
        val view = Mat4.lookAt(eye, floatArrayOf(0f, 0f, 0f), floatArrayOf(0f, 1f, 0f))
        val viewProj = Mat4.multiply(proj, view)
        val rotation = rotationMatrix()

        drawModel(viewProj, rotation, eye, model)

        val callback = captureCallback
        if (callback != null) {
            captureCallback = null
            callback(readScreen())
        }
}
