package com.photo3d.app.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.DMatch
import org.opencv.core.Mat
import org.opencv.core.MatOfDMatch
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.features2d.BFMatcher
import java.io.File
import kotlin.math.abs
import kotlin.math.max

/** Small OpenCV and matrix helpers for [PhotogrammetryEngine]. */
internal object CameraMath {
    // ------------------------------------------------------------ helpers


    fun matchGood(matcher: BFMatcher, a: Mat, b: Mat): List<DMatch> {
        val out = ArrayList<DMatch>()
        try {
            val matches = MatOfDMatch()
            matcher.match(a, b, matches)
            for (m in matches.toArray()) {
                if (m.distance < 70f) out.add(m)
            }
        } catch (_: Exception) {
            // Bad descriptors: treat as no matches for this pair.
        }
        return out
    }

    fun pointsMat(xy: DoubleArray): MatOfPoint2f {
        val count = xy.size / 2
        val arr = Array(count) { Point(xy[it * 2], xy[it * 2 + 1]) }
        return MatOfPoint2f(*arr)
    }

    fun sampleColor(thumb: IntArray, tw: Int, th: Int, u: Float, v: Float): FloatArray {
        val x = (u * tw).toInt().coerceIn(0, tw - 1)
        val y = (v * th).toInt().coerceIn(0, th - 1)
        val p = thumb[y * tw + x]
        return floatArrayOf(
            ((p shr 16) and 0xFF) / 255f,
            ((p shr 8) and 0xFF) / 255f,
            (p and 0xFF) / 255f,
        )
    }

    fun loadBitmap(file: File, maxSide: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        val longSide = max(opts.outWidth, opts.outHeight)
        var sample = 1
        while (longSide / (sample * 2) >= maxSide) sample *= 2
        val decode = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(file.absolutePath, decode)
    }

    // ---- small matrix helpers (row-major)

    fun transpose3(m: DoubleArray): DoubleArray =
        doubleArrayOf(m[0], m[3], m[6], m[1], m[4], m[7], m[2], m[5], m[8])

    fun mul3(a: DoubleArray, b: DoubleArray): DoubleArray {
        val out = DoubleArray(9)
        for (r in 0 until 3) for (c in 0 until 3) {
            out[r * 3 + c] = a[r * 3] * b[c] + a[r * 3 + 1] * b[3 + c] + a[r * 3 + 2] * b[6 + c]
        }
        return out
    }

    fun mulVec3(m: DoubleArray, v: DoubleArray): DoubleArray = doubleArrayOf(
        m[0] * v[0] + m[1] * v[1] + m[2] * v[2],
        m[3] * v[0] + m[4] * v[1] + m[5] * v[2],
        m[6] * v[0] + m[7] * v[1] + m[8] * v[2],
    )

    fun matTo3x3(m: Mat): DoubleArray {
        val out = DoubleArray(9)
        try {
            m.get(0, 0, out)
        } catch (_: Exception) {
            // Return identity if the matrix is not readable.
            out[0] = 1.0; out[4] = 1.0; out[8] = 1.0
        }
        return out
    }

    fun doubleArrayToMat(m: DoubleArray): Mat {
        val mat = Mat(3, 3, CvType.CV_64F)
        for (r in 0 until 3) for (c in 0 until 3) mat.put(r, c, m[r * 3 + c])
        return mat
    }

    /** Projection matrix rows for the first camera: P = [K | 0]. */
    fun projectionIdentity(k: DoubleArray): Array<DoubleArray> = Array(3) { i ->
        doubleArrayOf(k[i * 3], k[i * 3 + 1], k[i * 3 + 2], 0.0)
    }

    /** Projection matrix rows for a camera with pose (R, t): P = K [R | t]. */
    fun projectionFromPose(k: DoubleArray, r: DoubleArray, t: DoubleArray): Array<DoubleArray> =
        Array(3) { i ->
            doubleArrayOf(
                k[i * 3] * r[0] + k[i * 3 + 1] * r[3] + k[i * 3 + 2] * r[6],
                k[i * 3] * r[1] + k[i * 3 + 1] * r[4] + k[i * 3 + 2] * r[7],
                k[i * 3] * r[2] + k[i * 3 + 1] * r[5] + k[i * 3 + 2] * r[8],
                k[i * 3] * t[0] + k[i * 3 + 1] * t[1] + k[i * 3 + 2] * t[2],
            )
        }

    /** Linear (DLT) triangulation of one point from two cameras. */
    fun triangulate(
        p1: Array<DoubleArray>, p2: Array<DoubleArray>,
        x1: Double, y1: Double, x2: Double, y2: Double,
    ): DoubleArray? {
        val a = Mat(4, 4, CvType.CV_64F)
        for (c in 0 until 4) {
            a.put(0, c, x1 * p1[2][c] - p1[0][c])
            a.put(1, c, y1 * p1[2][c] - p1[1][c])
            a.put(2, c, x2 * p2[2][c] - p2[0][c])
            a.put(3, c, y2 * p2[2][c] - p2[1][c])
        }
        val w = Mat(); val u = Mat(); val vt = Mat()
        return try {
            Core.SVDecomp(a, w, u, vt)
            val sol = DoubleArray(4)
            vt.get(3, 0, sol)
            if (abs(sol[3]) < 1e-12) null
            else doubleArrayOf(sol[0] / sol[3], sol[1] / sol[3], sol[2] / sol[3])
        } catch (_: Exception) {
            null
        } finally {
            a.release(); w.release(); u.release(); vt.release()
        }
    }
}
