package com.photo3d.app.render

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Small column-major 4x4 matrix helper, enough for one camera and one rotating model. */
object Mat4 {

    fun multiply(a: FloatArray, b: FloatArray): FloatArray {
        val r = FloatArray(16)
        for (col in 0..3) {
            for (row in 0..3) {
                var sum = 0f
                for (k in 0..3) sum += a[k * 4 + row] * b[col * 4 + k]
                r[col * 4 + row] = sum
            }
        }
        return r
    }

    fun perspective(fovYDeg: Float, aspect: Float, near: Float, far: Float): FloatArray {
        val f = 1f / tan(fovYDeg * Math.PI.toFloat() / 360f)
        val r = FloatArray(16)
        r[0] = f / aspect
        r[5] = f
        r[10] = (far + near) / (near - far)
        r[11] = -1f
        r[14] = 2f * far * near / (near - far)
        return r
    }

    fun lookAt(eye: FloatArray, center: FloatArray, up: FloatArray): FloatArray {
        val fx = center[0] - eye[0]
        val fy = center[1] - eye[1]
        val fz = center[2] - eye[2]
        val fl = sqrt(fx * fx + fy * fy + fz * fz)
        val f = floatArrayOf(fx / fl, fy / fl, fz / fl)

        var sx = f[1] * up[2] - f[2] * up[1]
        var sy = f[2] * up[0] - f[0] * up[2]
        var sz = f[0] * up[1] - f[1] * up[0]
        val sl = sqrt(sx * sx + sy * sy + sz * sz)
        if (sl > 1e-6f) {
            sx /= sl; sy /= sl; sz /= sl
        }

        val ux = sy * f[2] - sz * f[1]
        val uy = sz * f[0] - sx * f[2]
        val uz = sx * f[1] - sy * f[0]

        val r = FloatArray(16)
        r[0] = sx; r[4] = sy; r[8] = sz
        r[1] = ux; r[5] = uy; r[9] = uz
        r[2] = -f[0]; r[6] = -f[1]; r[10] = -f[2]
        r[12] = -(sx * eye[0] + sy * eye[1] + sz * eye[2])
        r[13] = -(ux * eye[0] + uy * eye[1] + uz * eye[2])
        r[14] = f[0] * eye[0] + f[1] * eye[1] + f[2] * eye[2]
        r[15] = 1f
        return r
    }

    fun rotationX(angle: Float): FloatArray {
        val c = cos(angle)
        val s = sin(angle)
        val r = FloatArray(16)
        r[0] = 1f
        r[5] = c; r[9] = -s
        r[6] = s; r[10] = c
        r[15] = 1f
        return r
    }

    fun rotationY(angle: Float): FloatArray {
        val c = cos(angle)
        val s = sin(angle)
        val r = FloatArray(16)
        r[0] = c; r[8] = s
        r[2] = -s; r[10] = c
        r[5] = 1f
        r[15] = 1f
        return r
    }

    /** Upper-left 3x3 of a 4x4, for the normal matrix. */
    fun mat3(m: FloatArray): FloatArray =
        floatArrayOf(m[0], m[1], m[2], m[4], m[5], m[6], m[8], m[9], m[10])
}
