package com.photo3d.app.render

import android.graphics.Bitmap
import android.graphics.Matrix
import android.opengl.GLES30
import com.photo3d.app.mesh.Mesh
import java.nio.IntBuffer
import kotlin.math.PI

/** Draw, orthographic capture and shader building for [SceneRenderer]. */
    internal fun SceneRenderer.drawModel(viewProj: FloatArray, rotation: FloatArray, eye: FloatArray, model: Mesh) {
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

    internal fun SceneRenderer.renderOrtho(kind: Int) {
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

    internal fun SceneRenderer.readScreen(): Bitmap {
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

    internal fun SceneRenderer.buildProgram(vertexSource: String, fragmentSource: String): Int {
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

    internal fun SceneRenderer.compile(type: Int, source: String): Int {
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
