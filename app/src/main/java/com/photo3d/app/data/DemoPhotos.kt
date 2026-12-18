package com.photo3d.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import java.io.File
import java.io.FileOutputStream
import kotlin.math.sqrt
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.atan2
import kotlin.math.PI

/**
 * Dummy 40-photo set for testing without a real sculpture.
 *
 * Renders 40 views (every 9 degrees) of a procedural, textured "statue" shape
 * into JPEG files. The images are real multi-view renders with parallax and a
 * fixed texture, so the photogrammetry pipeline can be tested end to end and
 * should always succeed: it does not depend on a camera or a real object.
 *
 * Use the "Demo photos" button on the scan screen, or call
 * DemoPhotos.generate(context) from a test.
 */
object DemoPhotos {

    const val COUNT = 40
    const val STEP_DEGREES = 9

    /** Radius of the shape at height y in [-1, 1]. A lumpy vase / abstract bust. */
    private fun radius(y: Float, theta: Float): Float {
        val body = 0.42f + 0.20f * sin((y + 1f) * 1.7f)
        val shoulder = 0.10f * sin(y * 5.2f + 0.6f)
        val lumps = 0.035f * sin(theta * 5f + y * 3f) + 0.025f * cos(theta * 3f - y * 7f)
        return (body + shoulder + lumps).coerceIn(0.12f, 0.82f)
    }

    private fun radiusDerivative(y: Float, theta: Float): Float {
        // dR/dy, numeric difference with a small step.
        val h = 0.02f
        return (radius(y + h, theta) - radius(y - h, theta)) / (2f * h)
    }

    /** Plate: y between -1 and 1, x/z between -1 and 1. */
    private fun albedo(x: Float, y: Float, z: Float): FloatArray {
        val theta = atan2(z, x)
        // Patina bands + fine speckle give ORB many stable corners.
        val band = 0.5f + 0.5f * sin(theta * 9f + y * 14f)
        val check = if ((sin(theta * 6f) * sin(y * 11f)) > 0f) 0.18f else -0.10f
        val grin = if (y > -0.05f && y < 0.10f && sin(theta * 3f) > 0.55f) -0.30f else 0f
        val speck = 0.06f * sin(theta * 31f) * sin(y * 37f)
        val bronze = floatArrayOf(0.62f, 0.47f, 0.30f)
        val teal = floatArrayOf(0.24f, 0.44f, 0.43f)
        val r = bronze[0] * band + teal[0] * (1f - band) + check + grin + speck
        val g = bronze[1] * band + teal[1] * (1f - band) + check + grin + speck
        val b = bronze[2] * band + teal[2] * (1f - band) + check + grin + speck
        return floatArrayOf(r.coerceIn(0.02f, 0.95f), g.coerceIn(0.02f, 0.95f), b.coerceIn(0.02f, 0.95f))
    }

    private fun renderView(index: Int, width: Int, height: Int): Bitmap {
        val angle = index.toFloat() * STEP_DEGREES * PI.toFloat() / 180f
        val sinA = sin(angle)
        val cosA = cos(angle)
        // Camera looks from (sinA, 0, cosA) toward the origin. Orthographic rays.
        val lightX = 0.45f * cosA + 0.35f
        val lightY = 0.75f
        val lightZ = 0.45f * sinA + 0.55f
        val lightLen = sqrt(lightX * lightX + lightY * lightY + lightZ * lightZ)
        val lx = lightX / lightLen
        val ly = lightY / lightLen
        val lz = lightZ / lightLen

        val pixels = IntArray(width * height)
        val aspect = width.toFloat() / height.toFloat()
        val bgTop = 0xFFB8BEC8.toInt()
        val bgBot = 0xFF6E7682.toInt()

        for (py in 0 until height) {
            val v = 1.15f - 2.30f * py / (height - 1) // y in world, top to bottom
            // Background gradient behind the object.
            for (px in 0 until width) {
                val u = (2f * px / (width - 1) - 1f) * 1.15f * aspect
                val theta = atan2(0f, 0f) // unused, keeps imports simple
                val r = radius(v, theta)
                var color = if (py < height / 2) bgTop else bgBot
                val r2 = r * r
                val u2 = u * u
                if (v >= -1f && v <= 1f && u2 < r2) {
                    // Nearest surface along this pixel: t = sqrt(R(y)^2 - u^2).
                    val t = sqrt(r2 - u2)
                    // World point: P0 = right*u + up*v, camera at dir = (sinA, 0, cosA).
                    // right = (cosA, 0, -sinA), so world x/z follow.
                    val wx = cosA * u - sinA * t
                    val wz = -sinA * u - cosA * t
                    val wy = v
                    val th = atan2(wz, wx)
                    val dR = radiusDerivative(wy, th)
                    var nx = wx
                    var ny = -r * dR
                    var nz = wz
                    val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
                    nx /= nl; ny /= nl; nz /= nl
                    val alb = albedo(wx, wy, wz)
                    val diff = (nx * lx + ny * ly + nz * lz).coerceIn(0f, 1f)
                    // Camera is at (sinA, 0, cosA).
                    val viewDot = (nx * sinA + nz * cosA).coerceIn(0f, 1f)
                    val shade = 0.28f + 0.72f * diff
                    val rim = 0.18f * (1f - viewDot) * (1f - viewDot)
                    val rr = ((alb[0] * shade + rim) * 255f).toInt().coerceIn(0, 255)
                    val gg = ((alb[1] * shade + rim * 0.9f) * 255f).toInt().coerceIn(0, 255)
                    val bb = ((alb[2] * shade + rim * 0.8f) * 255f).toInt().coerceIn(0, 255)
                    color = Color.rgb(rr, gg, bb)
                }
                pixels[py * width + px] = color
            }
        }
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.setPixels(pixels, 0, width, 0, 0, width, height)
        return bmp
    }

    /** Create 40 demo photos in a temp folder and return them in rotation order. */
    fun generate(context: Context): List<File> {
        val dir = File(context.cacheDir, "demo_photos")
        if (!dir.exists()) dir.mkdirs()
        val out = ArrayList<File>(COUNT)
        val width = 640
        val height = 480
        for (i in 0 until COUNT) {
            val file = File(dir, "demo_%02d.jpg".format(i + 1))
            if (!file.exists()) {
                val bmp = renderView(i, width, height)
                FileOutputStream(file).use { stream ->
                    bmp.compress(Bitmap.CompressFormat.JPEG, 92, stream)
                }
                bmp.recycle()
            }
            out.add(file)
        }
        return out
    }
}
