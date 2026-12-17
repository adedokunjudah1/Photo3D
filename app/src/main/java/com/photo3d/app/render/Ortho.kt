package com.photo3d.app.render

import kotlin.math.sqrt

/**
 * Static helper: adds an orthographic projection to Mat4 (used for the blueprint views).
 * Kept in a small file so the rest of Mat4 stays unchanged.
 */
object Ortho {
    fun projection(halfWidth: Float, halfHeight: Float, near: Float, far: Float): FloatArray {
        val r = FloatArray(16)
        r[0] = 1f / halfWidth
        r[5] = 1f / halfHeight
        r[10] = -2f / (far - near)
        r[14] = -(far + near) / (far - near)
        r[15] = 1f
        return r
    }

    /** Rotate a vector by the transpose of a column-major 3x3 stored in a 4x4. */
    fun transposeMul(m: FloatArray, x: Float, y: Float, z: Float): FloatArray =
        floatArrayOf(
            m[0] * x + m[1] * y + m[2] * z,
            m[4] * x + m[5] * y + m[6] * z,
            m[8] * x + m[9] * y + m[10] * z,
        )

    fun normalize(v: FloatArray): FloatArray {
        val len = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        if (len < 1e-9f) return floatArrayOf(0f, 0f, -1f)
        return floatArrayOf(v[0] / len, v[1] / len, v[2] / len)
    }
}
