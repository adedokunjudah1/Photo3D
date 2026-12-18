package com.photo3d.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.photo3d.app.data.PhotogrammetryEngine
import com.photo3d.app.ui.theme.Pal
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfDouble
import org.opencv.features2d.BFMatcher
import org.opencv.features2d.ORB
import org.opencv.imgproc.Imgproc
import java.nio.ByteBuffer
import kotlin.math.min
import kotlin.math.sqrt

/** How far the sculpture looks from the camera guide ring. */
enum class DistanceHint(val label: String) {
    TOO_FAR("Move closer"),
    GOOD("Good distance"),
    TOO_CLOSE("Move back a little"),
}

/**
 * Photo checks done on the phone, quickly, right after a photo is taken.
 * OpenCV is used only for blur, light and overlap math.
 */
object CaptureAnalyzer {

    /** Coverage = how much of the inner circle is taken by the sculpture (0..1). */
    fun coverageFromBitmap(bitmap: Bitmap): Float {
        val w = 64
        val h = 48
        val small = Bitmap.createScaledBitmap(bitmap, w, h, true)
        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        if (small !== bitmap) small.recycle()
        var br = 0.0; var bg = 0.0; var bb = 0.0; var bn = 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                val border = x < 4 || y < 4 || x >= w - 4 || y >= h - 4
                if (!border) continue
                val p = pixels[y * w + x]
                br += (p shr 16) and 0xFF
                bg += (p shr 8) and 0xFF
                bb += p and 0xFF
                bn++
            }
        }
        if (bn == 0) return 0f
        br /= bn; bg /= bn; bb /= bn
        val cx = (w - 1) / 2f
        val cy = (h - 1) / 2f
        val radius = min(w, h) * 0.40f
        var total = 0
        var inside = 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                val dx = x - cx
                val dy = y - cy
                if (dx * dx + dy * dy > radius * radius) continue
                total++
                val p = pixels[y * w + x]
                val dr = ((p shr 16) and 0xFF) - br
                val dg = ((p shr 8) and 0xFF) - bg
                val db = (p and 0xFF) - bb
                if (sqrt(dr * dr + dg * dg + db * db) > 55.0) inside++
            }
        }
        return if (total == 0) 0f else inside.toFloat() / total
    }

    /** Same coverage, but straight from a CameraX Y plane (fast, no bitmap). */
    fun coverageFromY(buffer: ByteBuffer, width: Int, height: Int, rowStride: Int): Float {
        if (width <= 0 || height <= 0) return 0f
        val gw = 48
        val gh = 36
        val lum = IntArray(gw * gh)
        val copy = buffer.duplicate()
        for (y in 0 until gh) {
            val sy = (y * height / gh).coerceIn(0, height - 1)
            val rowStart = sy * rowStride
            for (x in 0 until gw) {
                val sx = (x * width / gw).coerceIn(0, width - 1)
                val idx = rowStart + sx
                lum[y * gw + x] = if (idx < copy.limit()) copy.get(idx).toInt() and 0xFF else 0
            }
        }
        var borderSum = 0.0; var bn = 0
        for (y in 0 until gh) {
            for (x in 0 until gw) {
                if (x < 3 || y < 3 || x >= gw - 3 || y >= gh - 3) {
                    borderSum += lum[y * gw + x]; bn++
                }
            }
        }
        if (bn == 0) return 0f
        val border = borderSum / bn
        val cx = (gw - 1) / 2f
        val cy = (gh - 1) / 2f
        val radius = gh * 0.40f
        var total = 0
        var inside = 0
        for (y in 0 until gh) {
            for (x in 0 until gw) {
                val dx = x - cx
                val dy = y - cy
                if (dx * dx + dy * dy > radius * radius) continue
                total++
                if (kotlin.math.abs(lum[y * gw + x] - border) > 26.0) inside++
            }
        }
        return if (total == 0) 0f else inside.toFloat() / total
    }

    fun hintFor(coverage: Float): DistanceHint = when {
        coverage < 0.14f -> DistanceHint.TOO_FAR
        coverage > 0.72f -> DistanceHint.TOO_CLOSE
        else -> DistanceHint.GOOD
    }

    /** Variance of the Laplacian. Below 100 means blurry. */
    fun blurVariance(bitmap: Bitmap): Double {
        PhotogrammetryEngine.ensureOpenCv()
        val rgba = Mat()
        Utils.bitmapToMat(bitmap, rgba)
        val gray = Mat()
        Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
        val lap = Mat()
        Imgproc.Laplacian(gray, lap, CvType.CV_64F)
        val mean = MatOfDouble()
        val std = MatOfDouble()
        Core.meanStdDev(lap, mean, std)
        val sd = std.toArray().firstOrNull() ?: 0.0
        rgba.release(); gray.release(); lap.release()
        return sd * sd
    }

    /** Mean brightness 0..255. Below 45 means too dark. */
    fun meanLight(bitmap: Bitmap): Double {
        PhotogrammetryEngine.ensureOpenCv()
        val rgba = Mat()
        Utils.bitmapToMat(bitmap, rgba)
        val gray = Mat()
        Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
        val mean = MatOfDouble()
        val std = MatOfDouble()
        Core.meanStdDev(gray, mean, std)
        val m = mean.toArray().firstOrNull() ?: 0.0
        rgba.release(); gray.release()
        return m
    }

    /** ORB descriptor matrix for the overlap check. */
    fun descriptors(bitmap: Bitmap): Mat? {
        PhotogrammetryEngine.ensureOpenCv()
        val rgba = Mat()
        Utils.bitmapToMat(bitmap, rgba)
        val gray = Mat()
        Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
        val orb = ORB.create(800)
        val kp = org.opencv.core.MatOfKeyPoint()
        val desc = Mat()
        orb.detectAndCompute(gray, Mat(), kp, desc)
        rgba.release(); gray.release()
        return if (desc.empty()) null else desc
    }

    /** Share of features in the smaller photo that match the other photo (0..1). */
    fun overlap(a: Mat, b: Mat): Float {
        if (a.empty() || b.empty()) return 0f
        val matcher = BFMatcher.create(Core.NORM_HAMMING, false)
        var good = 0
        var total = 0
        try {
            val matches = org.opencv.core.MatOfDMatch()
            matcher.match(a, b, matches)
            val arr = matches.toArray()
            total = arr.size
            for (m in arr) {
                if (m.distance < 70f) good++
            }
        } catch (_: Exception) {
            return 0f
        }
        val denom = maxOf(total, min(a.rows(), b.rows())).coerceAtLeast(1)
        return good.toFloat() / denom
    }
}

/** Big circle guide + ring colour. Green = good distance, red = too close or too far. */
@Composable
fun GuideCanvas(hint: DistanceHint, modifier: Modifier = Modifier) {
    val ringColor = if (hint == DistanceHint.GOOD) Pal.Good else Pal.Bad
    Canvas(modifier = modifier) {
        val radius = min(size.width, size.height) * 0.42f
        val center = Offset(size.width / 2f, size.height / 2f)
        // Dim everything outside the circle.
        drawCircle(color = Color(0x66000000), radius = radius, center = center)
        drawCircle(color = ringColor, radius = radius, center = center, style = Stroke(width = 7.dp.toPx()))
        drawCircle(
            color = ringColor.copy(alpha = 0.35f),
            radius = radius * 0.62f,
            center = center,
            style = Stroke(width = 2.dp.toPx()),
        )
    }
}

/** The three angle dots: LOW (look up), MID (eye level), HIGH (look down). */
@Composable
fun AngleDots(elevationDeg: Float) {
    val active = when {
        elevationDeg < -18f -> 2
        elevationDeg > 18f -> 0
        else -> 1
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val labels = listOf("LOW - look up", "MID - eye level", "HIGH - look down")
        for (i in 0 until 3) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 10.dp)) {
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(if (i == active) Pal.Gold else Color(0x66FFFFFF))
                )
                Text(
                    text = labels[i],
                    color = if (i == active) Pal.Gold else Pal.TextSecondary,
                    fontSize = 10.sp,
                    fontWeight = if (i == active) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
    }
}

/** Bottom guide text and the last message (error in red). */
@Composable
fun GuideBanner(guideText: String, message: String, isError: Boolean, hint: DistanceHint, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xCC0A1A3A))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = guideText,
            color = Pal.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Text(
            text = hint.label,
            color = if (hint == DistanceHint.GOOD) Pal.Good else Pal.Warn,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
        if (message.isNotEmpty()) {
            Text(
                text = message,
                color = if (isError) Pal.Bad else Pal.Good,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
        }
    }
}
