package com.photo3d.app.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.view.MotionEvent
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

/**
 * Offline OpenGL ES 3 viewer and sculpt workspace.
 *
 * Orbit mode: drag to turn a full 360 left/right and 360 up/down, pinch to zoom,
 * optional auto-turntable. Sculpt mode: one finger drags a brush over the surface.
 * Measure mode: one tap reports the hit point for the measure tool.
 */
class GlViewer(context: Context) : GLSurfaceView(context) {

    private val scene = SceneRenderer()
    private val density = resources.displayMetrics.density

    init {
        setEGLContextClientVersion(3)
        preserveEGLContextOnPause = true
        setEGLConfigChooser(8, 8, 8, 8, 24, 0)
        setRenderer(scene)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    fun setMesh(mesh: Mesh?) {
        queueEvent { scene.setMesh(mesh, false) }
    }

    /** Replace the preview mesh but keep the current sculpt undo history (casting toggles). */
    fun setPreviewMesh(mesh: Mesh?) {
        queueEvent { scene.setMesh(mesh, true) }
    }

    fun clearMesh() {
        queueEvent { scene.setMesh(null, false) }
    }

    fun setMaterial(material: MaterialPreset) {
        scene.material = material
    }

    /** 0 stops the turntable. 0.55 is a calm turn. */
    fun setTurntable(speed: Float) {
        scene.spin = speed
    }

    fun setTool(tool: SculptTool, radiusDp: Float, strength: Float, invert: Boolean) {
        scene.tool = tool
        scene.brushRadiusPx = radiusDp * density
        scene.strength = strength
        scene.invert = invert
    }

    fun resetView() {
        scene.resetView()
    }

    fun undo() {
        queueEvent { scene.undo() }
    }

    fun resetSculpt() {
        queueEvent { scene.resetSculpt() }
    }

    fun capture(callback: (Bitmap) -> Unit) {
        queueEvent { scene.requestCapture(callback) }
    }

    /** Orthographic white-background view: 0 = front, 1 = side, 2 = top. */
    fun captureOrtho(view: Int, callback: (Bitmap) -> Unit) {
        queueEvent { scene.requestOrtho(view, callback) }
    }

    /** Draw the mesh edges as a gold wireframe over the surface. */
    fun setWireframe(on: Boolean) {
        scene.wireframe = on
    }

    /**
     * Measure mode: a single tap on the model reports the hit point in mesh
     * local coordinates. Two taps give the distance between them.
     */
    fun setMeasureMode(enabled: Boolean, hit: (FloatArray) -> Unit) {
        scene.measureMode = enabled
        scene.onMeasure = if (enabled) hit else null
    }

    private var lastX = 0f
    private var lastY = 0f
    private var lastSpan = 0f
    private var sculpting = false
    private var lastSculptX = 0f
    private var lastSculptY = 0f
    private var downX = 0f
    private var downY = 0f
    private var moved = false

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
                lastSpan = 0f
                downX = event.x
                downY = event.y
                moved = false
                if (scene.tool.editsMesh) {
                    sculpting = true
                    lastSculptX = event.x
                    lastSculptY = event.y
                    scene.sculptAt(event.x, event.y)
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                lastSpan = span(event)
                sculpting = false
                moved = true
            }

            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount >= 2) {
                    val current = span(event)
                    if (lastSpan > 4f && current > 4f) scene.zoomBy(lastSpan / current)
                    lastSpan = current
                } else if (sculpting && scene.tool.editsMesh) {
                    val dx = event.x - lastSculptX
                    val dy = event.y - lastSculptY
                    if (dx * dx + dy * dy > 9f) {
                        lastSculptX = event.x
                        lastSculptY = event.y
                        scene.sculptAt(event.x, event.y)
                    }
                } else {
                    val dx = event.x - lastX
                    val dy = event.y - lastY
                    if (dx * dx + dy * dy > 16f) moved = true
                    scene.rotate(dx * 0.0085f, dy * 0.0085f)
                    lastX = event.x
                    lastY = event.y
                }
            }

            MotionEvent.ACTION_UP -> {
                val tapDx = event.x - downX
                val tapDy = event.y - downY
                if (scene.measureMode && !sculpting && !moved && tapDx * tapDx + tapDy * tapDy < 144f) {
                    val x = event.x
                    val y = event.y
                    queueEvent { scene.measureAt(x, y) }
                }
                lastSpan = 0f
                sculpting = false
            }

            MotionEvent.ACTION_CANCEL -> {
                lastSpan = 0f
                sculpting = false
            }
        }
        return true
    }

    private fun span(event: MotionEvent): Float {
        if (event.pointerCount < 2) return 0f
        val dx = event.getX(0) - event.getX(1)
        val dy = event.getY(0) - event.getY(1)
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }

    private class SceneRenderer : GLSurfaceView.Renderer {

        @Volatile var spin = 0.55f
        @Volatile var material: MaterialPreset = Materials[0]
        @Volatile var tool: SculptTool = SculptTool.ORBIT
        @Volatile var brushRadiusPx = 44f * 2.5f
        @Volatile var strength = 0.6f
        @Volatile var invert = false
        @Volatile var wireframe = false
        @Volatile var measureMode = false
        @Volatile var onMeasure: ((FloatArray) -> Unit)? = null

        private val sculpt = SculptEngine()

        private var program = 0
        private var bgProgram = 0
        private var uMvp = 0
        private var uRot = 0
        private var uOffset = 0
        private var uEye = 0
        private var uBase = 0
        private var uRough = 0
        private var uMetal = 0
        private var uNoise = 0
        private var uUseColor = 0
        private var uBgRes = 0

        private var vao = 0
        private var bgVao = 0
        private var vbo = 0
        private var ibo = 0
        private var colorVbo = 0
        private var wireIbo = 0
        private var wireCount = 0
        private var hasColors = false

        private var mesh: Mesh? = null
        private var original: FloatArray? = null
        private val undoStack = ArrayDeque<FloatArray>()
        private var lastUndoTime = 0L
        private var center = floatArrayOf(0f, 0f, 0f)
        private var indexCount = 0

        private var surfaceWidth = 1
        private var surfaceHeight = 1

        private var yaw = -0.5f
        private var pitch = 0.12f
        private var zoom = 1f
        private var lastFrameNanos = 0L

        private var captureCallback: ((Bitmap) -> Unit)? = null
        private var orthoView = -1
        private var orthoCallback: ((Bitmap) -> Unit)? = null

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

            program = buildProgram(VERTEX_SHADER, FRAGMENT_SHADER)
            uMvp = GLES30.glGetUniformLocation(program, "uMvp")
            uRot = GLES30.glGetUniformLocation(program, "uRot")
            uOffset = GLES30.glGetUniformLocation(program, "uOffset")
            uEye = GLES30.glGetUniformLocation(program, "uEye")
            uBase = GLES30.glGetUniformLocation(program, "uBase")
            uRough = GLES30.glGetUniformLocation(program, "uRough")
            uMetal = GLES30.glGetUniformLocation(program, "uMetal")
            uNoise = GLES30.glGetUniformLocation(program, "uNoise")
            uUseColor = GLES30.glGetUniformLocation(program, "uUseColor")

            bgProgram = buildProgram(BG_VERTEX_SHADER, BG_FRAGMENT_SHADER)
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

        private fun upload(value: Mesh) {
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

        private fun edgeKey(a: Int, b: Int): Long {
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

        private fun cameraDistance(): Float {
            val aspect = surfaceWidth.toFloat() / surfaceHeight.toFloat()
            val tanHalf = tan(FOV_DEG * Math.PI.toFloat() / 360f)
            val fitV = 0.70f / tanHalf
            val fitH = 0.70f / (tanHalf * max(0.35f, aspect))
            return max(fitV, fitH) * 1.10f * zoom
        }

        private fun rotationMatrix(): FloatArray =
            Mat4.multiply(Mat4.rotationY(yaw), Mat4.rotationX(pitch))

        fun sculptAt(px: Float, py: Float) {
            val m = mesh ?: return
            if (!tool.editsMesh) return
            val dist = cameraDistance()
            val aspect = surfaceWidth.toFloat() / surfaceHeight.toFloat()
            val tanHalf = tan(FOV_DEG * Math.PI.toFloat() / 360f)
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
            val tanHalf = tan(FOV_DEG * Math.PI.toFloat() / 360f)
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

        // ------------------------------------------------------------ draw

        override fun onDrawFrame(gl: GL10?) {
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
            val proj = Mat4.perspective(FOV_DEG, aspect, 0.05f, 60f)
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

        private fun drawModel(viewProj: FloatArray, rotation: FloatArray, eye: FloatArray, model: Mesh) {
            GLES30.glUseProgram(program)
            GLES30.glUniformMatrix4fv(uMvp, 1, false, viewProj, 0)
            GLES30.glUniformMatrix3fv(uRot, 1, false, Mat4.mat3(rotation), 0)
            GLES30.glUniform3f(uOffset, -center[0], -center[1], -center[2])
            GLES30.glUniform3f(uEye, eye[0], eye[1], eye[2])
            val mat = material
            GLES30.glUniform3f(uBase, mat.base[0], mat.base[1], mat.base[2])
            GLES30.glUniform1f(uRough, mat.roughness)
            GLES30.glUniform1f(uMetal, mat.metallic)
            GLES30.glUniform1f(uNoise, mat.noise)
            GLES30.glUniform1f(uUseColor, if (hasColors) 1f else 0f)
            GLES30.glBindVertexArray(vao)
            val wire = wireframe
            if (wire) {
                GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL)
                GLES30.glPolygonOffset(1.5f, 1.5f)
            }
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, indexCount, GLES30.GL_UNSIGNED_INT, 0)
            if (wire) {
                GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)
                if (wireCount > 0) {
                    GLES30.glUniform1f(uUseColor, 0f)
                    GLES30.glUniform3f(uBase, 1f, 0.78f, 0.05f)
                    GLES30.glUniform1f(uRough, 0.85f)
                    GLES30.glUniform1f(uMetal, 0f)
                    GLES30.glUniform1f(uNoise, 0f)
                    GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, wireIbo)
                    GLES30.glDrawElements(GLES30.GL_LINES, wireCount, GLES30.GL_UNSIGNED_INT, 0)
                    GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ibo)
                }
            }
            GLES30.glBindVertexArray(0)
        }

        private fun renderOrtho(kind: Int) {
            val model = mesh ?: return
            val cb = orthoCallback
            orthoCallback = null
            GLES30.glClearColor(1f, 1f, 1f, 1f)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
            GLES30.glEnable(GLES30.GL_DEPTH_TEST)

            val aspect = surfaceWidth.toFloat() / surfaceHeight.toFloat()
            val halfH = 0.74f
            val halfW = halfH * aspect
            val proj = Ortho.projection(halfW, halfH, 0.1f, 10f)
            val eye = floatArrayOf(0f, 0f, 3f)
            val view = Mat4.lookAt(eye, floatArrayOf(0f, 0f, 0f), floatArrayOf(0f, 1f, 0f))
            val viewProj = Mat4.multiply(proj, view)
            val rot = when (kind) {
                1 -> Mat4.rotationY(Math.PI.toFloat() / 2f)
                2 -> Mat4.rotationX(Math.PI.toFloat() / 2f)
                else -> FloatArray(16).also { it[0] = 1f; it[5] = 1f; it[10] = 1f; it[15] = 1f }
            }
            drawModel(viewProj, rot, eye, model)
            val shot = readScreen()
            GLES30.glClearColor(0.043f, 0.048f, 0.059f, 1f)
            if (cb != null) cb(shot)
        }

        private fun readScreen(): Bitmap {
            val width = surfaceWidth
            val height = surfaceHeight
            val pixels = IntBuffer.allocate(width * height)
            GLES30.glReadPixels(0, 0, width, height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
            pixels.rewind()
            val raw = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            raw.copyPixelsFromBuffer(pixels)
            val flipped = Bitmap.createBitmap(
                raw, 0, 0, width, height,
                Matrix().apply { postScale(1f, -1f) },
                false,
            )
            raw.recycle()
            return flipped
        }

        private fun buildProgram(vertexSource: String, fragmentSource: String): Int {
            val vertex = compile(GLES30.GL_VERTEX_SHADER, vertexSource)
            val fragment = compile(GLES30.GL_FRAGMENT_SHADER, fragmentSource)
            val id = GLES30.glCreateProgram()
            GLES30.glAttachShader(id, vertex)
            GLES30.glAttachShader(id, fragment)
            GLES30.glBindAttribLocation(id, 0, "aPos")
            GLES30.glBindAttribLocation(id, 1, "aNrm")
            GLES30.glBindAttribLocation(id, 2, "aCol")
            GLES30.glLinkProgram(id)
            val status = IntArray(1)
            GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, status, 0)
            if (status[0] != GLES30.GL_TRUE) {
                throw IllegalStateException("Shader link failed: " + GLES30.glGetProgramInfoLog(id))
            }
            GLES30.glDeleteShader(vertex)
            GLES30.glDeleteShader(fragment)
            return id
        }

        private fun compile(type: Int, source: String): Int {
            val shader = GLES30.glCreateShader(type)
            GLES30.glShaderSource(shader, source)
            GLES30.glCompileShader(shader)
            val status = IntArray(1)
            GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
            if (status[0] != GLES30.GL_TRUE) {
                throw IllegalStateException("Shader compile failed: " + GLES30.glGetShaderInfoLog(shader))
            }
            return shader
        }
    }

    private companion object {
        const val FOV_DEG = 34f

        val BG_VERTEX_SHADER = """
            #version 300 es
            void main() {
                vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
                gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
            }
        """.trimIndent()

        val BG_FRAGMENT_SHADER = """
            #version 300 es
            precision mediump float;
            uniform vec2 uRes;
            out vec4 fragColor;
            void main() {
                vec2 p = gl_FragCoord.xy / uRes;
                float r = distance(p, vec2(0.5, 0.60));
                vec3 top = vec3(0.090, 0.100, 0.122);
                vec3 bot = vec3(0.026, 0.029, 0.037);
                vec3 col = mix(bot, top, smoothstep(0.0, 1.0, p.y));
                col *= 1.0 - 0.55 * smoothstep(0.22, 0.95, r);
                fragColor = vec4(col, 1.0);
            }
        """.trimIndent()

        val VERTEX_SHADER = """
            #version 300 es
            in vec3 aPos;
            in vec3 aNrm;
            in vec3 aCol;
            uniform mat4 uMvp;
            uniform mat3 uRot;
            uniform vec3 uOffset;
            out vec3 vN;
            out vec3 vW;
            out vec3 vCol;
            void main() {
                vec3 p = uRot * aPos + uOffset;
                vN = uRot * aNrm;
                vW = p;
                vCol = aCol;
                gl_Position = uMvp * vec4(p, 1.0);
            }
        """.trimIndent()

        val FRAGMENT_SHADER = """
            #version 300 es
            precision mediump float;
            in vec3 vN;
            in vec3 vW;
            in vec3 vCol;
            uniform vec3 uEye;
            uniform vec3 uBase;
            uniform float uRough;
            uniform float uMetal;
            uniform float uNoise;
            uniform float uUseColor;
            out vec4 fragColor;

            float hash3(vec3 p) {
                return fract(sin(dot(p, vec3(12.9898, 78.233, 37.719))) * 43758.5453);
            }

            void main() {
                vec3 n = normalize(vN);
                vec3 v = normalize(uEye - vW);
                vec3 base = mix(uBase, vCol, uUseColor);
                if (uNoise > 0.0) {
                    float h = hash3(floor(vW * 190.0));
                    float h2 = hash3(floor(vW * 55.0));
                    base *= 0.80 + 0.22 * h + 0.12 * h2;
                }

                vec3 key = normalize(vec3(-0.48, 0.74, 0.58));
                vec3 fill = normalize(vec3(0.78, 0.08, 0.42));
                vec3 rimDir = normalize(vec3(0.30, 0.42, -0.86));

                float dKey = max(dot(n, key), 0.0);
                float dFill = max(dot(n, fill), 0.0);
                float dRim = max(dot(n, rimDir), 0.0);
                vec3 amb = mix(vec3(0.17, 0.15, 0.14), vec3(0.42, 0.45, 0.50), n.y * 0.5 + 0.5);

                vec3 diffuse = base * (1.0 - uMetal * 0.85)
                    * (amb * 0.55
                        + vec3(1.00, 0.95, 0.88) * dKey * 0.86
                        + vec3(0.70, 0.80, 1.00) * dFill * 0.22);

                vec3 h = normalize(key + v);
                float shin = mix(160.0, 10.0, uRough);
                float spec = pow(max(dot(n, h), 0.0), shin) * mix(0.95, 0.12, uRough);
                vec3 f0 = mix(vec3(0.04), base, uMetal);
                float fres = pow(1.0 - max(dot(n, v), 0.0), 3.2);

                vec3 col = diffuse + f0 * (spec * (1.2 + uMetal) + dRim * 0.55 + fres * 0.35);
                fragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
            }
        """.trimIndent()
    }
}
