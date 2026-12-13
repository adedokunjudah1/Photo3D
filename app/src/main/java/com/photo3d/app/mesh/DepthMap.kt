package com.photo3d.app.mesh

import kotlin.math.floor

/**
 * A depth field: one value per pixel, 0 = far, 1 = near.
 */
class DepthMap(
    val width: Int,
    val height: Int,
    val values: FloatArray,
    val mode: String,
) {
    val aspect: Float get() = width.toFloat() / height.toFloat()

    /** Bilinear sample. [u] and [v] run 0..1, v = 0 is the top of the photo. */
    fun sample(u: Float, v: Float): Float {
        val x = (u * (width - 1)).coerceIn(0f, (width - 1).toFloat())
        val y = (v * (height - 1)).coerceIn(0f, (height - 1).toFloat())
        val x0 = floor(x).toInt()
        val y0 = floor(y).toInt()
        val x1 = (x0 + 1).coerceAtMost(width - 1)
        val y1 = (y0 + 1).coerceAtMost(height - 1)
        val fx = x - x0
        val fy = y - y0
        val a = values[y0 * width + x0]
        val b = values[y0 * width + x1]
        val c = values[y1 * width + x0]
        val d = values[y1 * width + x1]
        val top = a + (b - a) * fx
        val bottom = c + (d - c) * fx
        return top + (bottom - top) * fy
    }
}
