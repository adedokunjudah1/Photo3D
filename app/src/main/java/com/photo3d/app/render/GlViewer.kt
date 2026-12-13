package com.photo3d.app.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Handler
import android.os.Looper
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.view.MotionEvent
import com.photo3d.app.mesh.Mesh
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.IntBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.max
import kotlin.math.tan

/**
 * Shows the sculpted model with a matte clay material and a soft rim light.
 * The model turns by itself, and you can drag to turn it and pinch to zoom.
 */
class GlViewer(context: Context) : GLSurfaceView(context) {

    private val scene = SceneRenderer()

    init {
        setEGLContextClientVersion(3)
        preserveEGLContextOnPause = true
        setEGLConfigChooser(8, 8, 8, 8, 24, 0)
        setRenderer(scene)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    fun setMesh(mesh: Mesh, texture: Bitmap?) {
        queueEvent {
            scene.setMesh(mesh)
            if (texture != null) scene.setTexture(texture)
        }
    }

    fun clearMesh() {
        queueEvent { scene.setMesh(null) }
    }

    fun setSculpted(value: Boolean) {
        scene.sculpted = value
    }

    fun setSpin(value: Float) {
        scene.spin = value
    }

    fun resetView() {
        scene.resetView()
    }

    fun capture(callback: (Bitmap) -> Unit) {
        queueEvent { scene.requestCapture(callback) }
    }

    private var lastX = 0f
    private var lastY = 0f
    private var lastSpan = 0f

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
                lastSpan = 0f
            }

            MotionEvent.ACTION_POINTER_DOWN -> lastSpan = span(event)

            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount >= 2) {
                    val current = span(event)
                    if (lastSpan > 4f && current > 4f) {
                        scene.zoomBy(lastSpan / current)
                    }
                    lastSpan = current
                } else {
                    scene.rotate((event.x - lastX) * 0.0075f, (event.y - lastY) * 0.006f)
                    lastX = event.x
                    lastY = event.y
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> lastSpan = 0f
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

        @Volatile var spin = 0.8f
        @Volatile var sculpted = true

        private var program = 0
        private var uMvp = 0
        private var uRot = 0
        private var uOffset = 0
        private var uEye = 0
        private var uTex = 0
        private var uClay = 0
        private var uPhotoMix = 0
        private var uUseTex = 0
        private var uRim = 0

        private var vbo = 0
        private var ibo = 0
        private var textureId = 0

        private var mesh: Mesh? = null
        private var indexBuffer: IntBuffer? = null
        private var offsets = IntArray(4)
        private var counts = IntArray(4)

        private var surfaceWidth = 1
        private var surfaceHeight = 1

        private var yaw = -0.45f
        private var pitch = 0.06f
        private var zoom = 1f
        private var lastFrameNanos = 0L
        private var captureCallback: ((Bitmap) -> Unit)? = null
        private val mainHandler = Handler(Looper.getMainLooper())

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            GLES30.glClearColor(0.043f, 0.048f, 0.059f, 1f)
            GLES30.glEnable(GLES30.GL_DEPTH_TEST)
            GLES30.glDisable(GLES30.GL_CULL_FACE)
            program = buildProgram(VERTEX_SHADER, FRAGMENT_SHADER)
            uMvp = GLES30.glGetUniformLocation(program, "uMvp")
            uRot = GLES30.glGetUniformLocation(program, "uRot")
            uOffset = GLES30.glGetUniformLocation(program, "uOffset")
            uEye = GLES30.glGetUniformLocation(program, "uEye")
            uTex = GLES30.glGetUniformLocation(program, "uTex")
            uClay = GLES30.glGetUniformLocation(program, "uClay")
            uPhotoMix = GLES30.glGetUniformLocation(program, "uPhotoMix")
            uUseTex = GLES30.glGetUniformLocation(program, "uUseTex")
            uRim = GLES30.glGetUniformLocation(program, "uRim")
            mesh?.let { upload(it) }
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            surfaceWidth = max(1, width)
            surfaceHeight = max(1, height)
            GLES30.glViewport(0, 0, surfaceWidth, surfaceHeight)
        }

        fun setMesh(value: Mesh?) {
            mesh = value
            if (value == null) {
                zoom = 1f
                yaw = -0.45f
                pitch = 0.06f
                return
            }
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
                GLES30.GL_STATIC_DRAW,
            )

            val indexBuffer = ByteBuffer.allocateDirect(value.indices.size * 4)
                .order(ByteOrder.nativeOrder()).asIntBuffer()
            indexBuffer.put(value.indices).position(0)
            this.indexBuffer = indexBuffer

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

            var running = 0
            for (g in 0 until 4) {
                counts[g] = value.groups[g]
                offsets[g] = running
                running += value.groups[g]
            }
        }

        fun setTexture(bitmap: Bitmap) {
            val ids = IntArray(1)
            if (textureId != 0) GLES30.glDeleteTextures(1, intArrayOf(textureId), 0)
            GLES30.glGenTextures(1, ids, 0)
            textureId = ids[0]
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textureId)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, bitmap, 0)
            GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        }

        fun rotate(dYaw: Float, dPitch: Float) {
            yaw += dYaw
            pitch = (pitch + dPitch).coerceIn(-0.85f, 0.85f)
        }

        fun zoomBy(factor: Float) {
            zoom = (zoom * factor).coerceIn(0.55f, 2.4f)
        }

        fun resetView() {
            yaw = -0.45f
            pitch = 0.06f
            zoom = 1f
        }

        fun requestCapture(callback: (Bitmap) -> Unit) {
            captureCallback = callback
        }

        override fun onDrawFrame(gl: GL10?) {
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
            val model = mesh ?: return

            val now = System.nanoTime()
            val dt = if (lastFrameNanos == 0L) 0f else ((now - lastFrameNanos) / 1_000_000_000.0).toFloat()
            lastFrameNanos = now
            if (spin > 0.01f) yaw += dt * spin * 1.35f

            val aspect = surfaceWidth.toFloat() / surfaceHeight.toFloat()
            val tanHalf = tan(FOV_DEG * Math.PI.toFloat() / 360f)
            val halfH = model.height * 0.5f
            val fitV = halfH / tanHalf
            val fitH = model.halfWidth / (tanHalf * max(0.35f, aspect))
            val distance = max(fitV, fitH) * 1.30f * zoom

            val eye = floatArrayOf(0f, 0f, distance)
            val proj = Mat4.perspective(FOV_DEG, aspect, 0.05f, 60f)
            val view = Mat4.lookAt(eye, floatArrayOf(0f, 0f, 0f), floatArrayOf(0f, 1f, 0f))
            val viewProj = Mat4.multiply(proj, view)
            val rotation = Mat4.multiply(Mat4.rotationY(yaw), Mat4.rotationX(pitch))

            GLES30.glUseProgram(program)
            GLES30.glUniformMatrix4fv(uMvp, 1, false, viewProj, 0)
            GLES30.glUniformMatrix3fv(uRot, 1, false, Mat4.mat3(rotation), 0)
            GLES30.glUniform3f(uOffset, 0f, -model.centerY, 0f)
            GLES30.glUniform3f(uEye, 0f, 0f, distance)
            GLES30.glUniform1i(uTex, 0)

            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
            val stride = 8 * 4
            GLES30.glEnableVertexAttribArray(0)
            GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0)
            GLES30.glEnableVertexAttribArray(1)
            GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, stride, 12)
            GLES30.glEnableVertexAttribArray(2)
            GLES30.glVertexAttribPointer(2, 2, GLES30.GL_FLOAT, false, stride, 24)
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ibo)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textureId)

            // Front: the photo itself, or plain clay in sculpture mode.
            drawGroup(0, textureId != 0, if (sculpted) 0f else 1f,
                floatArrayOf(0.88f, 0.85f, 0.79f), 0.9f)
            // Back and rim: clay so the object reads as a solid sculpture.
            drawGroup(1, false, 0f, floatArrayOf(0.72f, 0.70f, 0.66f), 0.8f)
            drawGroup(2, false, 0f, floatArrayOf(0.34f, 0.33f, 0.31f), 0.5f)
            drawGroup(3, false, 0f, floatArrayOf(0.27f, 0.275f, 0.285f), 0.35f)

            GLES30.glDisableVertexAttribArray(0)
            GLES30.glDisableVertexAttribArray(1)
            GLES30.glDisableVertexAttribArray(2)

            val callback = captureCallback
            if (callback != null) {
                captureCallback = null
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
                mainHandler.post { callback(flipped) }
            }
        }

        private fun drawGroup(index: Int, useTexture: Boolean, photoMix: Float, clay: FloatArray, rim: Float) {
            val count = counts[index]
            if (count == 0) return
            GLES30.glUniform1i(uUseTex, if (useTexture) 1 else 0)
            GLES30.glUniform1f(uPhotoMix, photoMix)
            GLES30.glUniform3f(uClay, clay[0], clay[1], clay[2])
            GLES30.glUniform1f(uRim, rim)
            GLES30.glDrawElements(
                GLES30.GL_TRIANGLES,
                count * 3,
                GLES30.GL_UNSIGNED_INT,
                offsets[index] * 3 * 4,
            )
        }

        private fun buildProgram(vertexSource: String, fragmentSource: String): Int {
            val vertex = compile(GLES30.GL_VERTEX_SHADER, vertexSource)
            val fragment = compile(GLES30.GL_FRAGMENT_SHADER, fragmentSource)
            val id = GLES30.glCreateProgram()
            GLES30.glAttachShader(id, vertex)
            GLES30.glAttachShader(id, fragment)
            GLES30.glBindAttribLocation(id, 0, "aPos")
            GLES30.glBindAttribLocation(id, 1, "aNrm")
            GLES30.glBindAttribLocation(id, 2, "aUv")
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

        val VERTEX_SHADER = """
            #version 300 es
            in vec3 aPos;
            in vec3 aNrm;
            in vec2 aUv;
            uniform mat4 uMvp;
            uniform mat3 uRot;
            uniform vec3 uOffset;
            out vec3 vN;
            out vec2 vUv;
            out vec3 vW;
            out float vObjY;
            void main() {
                vec3 p = uRot * aPos + uOffset;
                vN = uRot * aNrm;
                vUv = aUv;
                vW = p;
                vObjY = aPos.y;
                gl_Position = uMvp * vec4(p, 1.0);
            }
        """.trimIndent()

        val FRAGMENT_SHADER = """
            #version 300 es
            precision mediump float;
            in vec3 vN;
            in vec2 vUv;
            in vec3 vW;
            in float vObjY;
            uniform sampler2D uTex;
            uniform vec3 uEye;
            uniform vec3 uClay;
            uniform float uPhotoMix;
            uniform int uUseTex;
            uniform float uRim;
            out vec4 fragColor;
            void main() {
                vec3 n = normalize(vN);
                vec3 v = normalize(uEye - vW);
                vec3 base = uClay;
                if (uUseTex == 1) {
                    base = mix(uClay, texture(uTex, vUv).rgb, uPhotoMix);
                }
                vec3 key = normalize(vec3(-0.45, 0.72, 0.66));
                vec3 fill = normalize(vec3(0.70, 0.04, 0.42));
                float d = max(dot(n, key), 0.0);
                float f = max(dot(n, fill), 0.0);
                float wrap = d * 0.88 + 0.12;
                float rim = pow(1.0 - max(dot(n, v), 0.0), 3.0);
                float ao = mix(0.74, 1.0, smoothstep(-0.55, 0.12, vObjY));
                vec3 col = base * (0.17 + 0.84 * wrap + 0.22 * f) * ao;
                col += vec3(0.72, 0.84, 1.0) * rim * 0.30 * uRim;
                fragColor = vec4(col, 1.0);
            }
        """.trimIndent()
    }
}
