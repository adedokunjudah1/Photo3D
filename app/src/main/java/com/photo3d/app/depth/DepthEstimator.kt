package com.photo3d.app.depth

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import com.photo3d.app.mesh.DepthMap
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * On-device depth estimation.
 *
 * Primary path: Depth Anything V2 (small, int8) as ONNX, run with ONNX Runtime for Android.
 * Fallback path: a fast depth field built from the pixels, so the app always sculpts a model.
 */
class DepthEstimator(private val context: Context) {

    private var session: OrtSession? = null

    /** Loads the model now, so the first photo is quick. */
    @Synchronized
    fun warmUp() {
        ensureSession { _, _ -> }
    }

    @Synchronized
    fun estimate(bitmap: Bitmap, onStep: (String, Float?) -> Unit): DepthMap {
        return try {
            modelDepth(bitmap, onStep)
        } catch (t: Throwable) {
            onStep("Fast depth (model not ready)…", null)
            liteDepth(bitmap)
        }
    }

    private fun ensureSession(onStep: (String, Float?) -> Unit): OrtSession {
        session?.let { return it }

        val modelFile = File(context.filesDir, MODEL_NAME)
        if (!modelFile.exists() || modelFile.length() < 1_000_000L) {
            onStep("Unpacking depth model…", null)
            context.assets.open(MODEL_ASSET).use { input ->
                modelFile.outputStream().use { output -> input.copyTo(output, 1 shl 16) }
            }
        }

        onStep("Starting depth engine…", null)
        val env = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setIntraOpNumThreads(max(1, min(4, Runtime.getRuntime().availableProcessors())))
        }
        val created = env.createSession(modelFile.absolutePath, options)
        session = created
        return created
    }

    private fun modelDepth(bitmap: Bitmap, onStep: (String, Float?) -> Unit): DepthMap {
        val session = ensureSession(onStep)
        onStep("Reading depth…", null)

        val bw = bitmap.width
        val bh = bitmap.height
        val frame = Bitmap.createBitmap(INPUT, INPUT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(frame)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

        // Fill the frame with a blurred "cover" copy, then draw the photo fitted inside.
        val cover = max(INPUT.toFloat() / bw, INPUT.toFloat() / bh)
        val coverW = bw * cover
        val coverH = bh * cover
        val tiny = Bitmap.createScaledBitmap(bitmap, 32, max(1, (32f * bh / bw).roundToInt()), true)
        canvas.drawBitmap(
            tiny,
            null,
            RectF((INPUT - coverW) / 2f, (INPUT - coverH) / 2f, (INPUT + coverW) / 2f, (INPUT + coverH) / 2f),
            paint,
        )
        tiny.recycle()

        val fit = min(INPUT.toFloat() / bw, INPUT.toFloat() / bh)
        val dw = bw * fit
        val dh = bh * fit
        val ox = (INPUT - dw) / 2f
        val oy = (INPUT - dh) / 2f
        canvas.drawBitmap(bitmap, null, RectF(ox, oy, ox + dw, oy + dh), paint)

        val px = IntArray(INPUT * INPUT)
        frame.getPixels(px, 0, INPUT, 0, 0, INPUT, INPUT)
        frame.recycle()

        val plane = INPUT * INPUT
        val input = FloatArray(3 * plane)
        for (i in 0 until plane) {
            val c = px[i]
            input[i] = (((c shr 16) and 0xFF) / 255f - 0.5f) / 0.5f
            input[i + plane] = (((c shr 8) and 0xFF) / 255f - 0.5f) / 0.5f
            input[i + 2 * plane] = ((c and 0xFF) / 255f - 0.5f) / 0.5f
        }

        val env = OrtEnvironment.getEnvironment()
        val raw = FloatArray(plane)
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 3, INPUT.toLong(), INPUT.toLong()))
            .use { tensor ->
                val feeds = mapOf(session.inputNames.first() to tensor)
                session.run(feeds).use { result ->
                    (result[0] as OnnxTensor).floatBuffer.get(raw)
                }
            }

        // Crop the letterbox padding back off, keeping the photo's own aspect ratio.
        val cw = max(8, dw.roundToInt())
        val ch = max(8, dh.roundToInt())
        val crop = FloatArray(cw * ch)
        for (y in 0 until ch) {
            val sy = min(INPUT - 1, (oy + (y.toFloat() / ch) * dh).roundToInt())
            for (x in 0 until cw) {
                val sx = min(INPUT - 1, (ox + (x.toFloat() / cw) * dw).roundToInt())
                crop[y * cw + x] = raw[sy * INPUT + sx]
            }
        }

        normalize(crop, 0.02f, 0.985f)
        edgeFalloff(crop, cw, ch)
        boxBlur(crop, cw, ch, 1)

        return DepthMap(cw, ch, crop, "Depth Anything V2 · on device")
    }

    /** Fast, keyless depth: soft radial bulge plus tone and ground cues. */
    private fun liteDepth(bitmap: Bitmap): DepthMap {
        val aspect = bitmap.width.toFloat() / bitmap.height
        val longSide = 200
        val w = if (aspect >= 1f) longSide else max(48, (longSide * aspect).roundToInt())
        val h = if (aspect >= 1f) max(48, (longSide / aspect).roundToInt()) else longSide

        val small = Bitmap.createScaledBitmap(bitmap, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        small.recycle()

        val depth = FloatArray(w * h)
        for (y in 0 until h) {
            val ny = y.toFloat() / (h - 1)
            for (x in 0 until w) {
                val nx = x.toFloat() / (w - 1)
                val c = px[y * w + x]
                val lum = (0.299f * ((c shr 16) and 0xFF) +
                    0.587f * ((c shr 8) and 0xFF) +
                    0.114f * (c and 0xFF)) / 255f
                val dx = (nx - 0.5f) * 2f
                val dy = (ny - 0.5f) * 2f
                val radial = max(0f, 1f - sqrt(dx * dx * 0.72f + dy * dy * 0.9f))
                depth[y * w + x] = 0.6f * radial + 0.28f * lum + 0.12f * ny
            }
        }
        boxBlur(depth, w, h, max(2, longSide / 40))
        normalize(depth, 0.01f, 0.99f)
        edgeFalloff(depth, w, h)
        return DepthMap(w, h, depth, "Fast depth · on device")
    }

    private fun normalize(data: FloatArray, lo: Float, hi: Float) {
        val step = max(1, data.size / 40000)
        val sample = ArrayList<Float>(data.size / step + 1)
        var i = 0
        while (i < data.size) {
            sample.add(data[i])
            i += step
        }
        sample.sort()
        val low = sample[(sample.size * lo).toInt().coerceIn(0, sample.size - 1)]
        val high = sample[(sample.size * hi).toInt().coerceIn(0, sample.size - 1)]
        val span = max(1e-5f, high - low)
        for (k in data.indices) data[k] = ((data[k] - low) / span).coerceIn(0f, 1f)
    }

    private fun boxBlur(data: FloatArray, w: Int, h: Int, radius: Int) {
        if (radius < 1) return
        val src = data.copyOf()
        val window = radius * 2 + 1
        repeat(2) {
            val tmp = FloatArray(w * h)
            for (y in 0 until h) {
                val row = y * w
                var sum = 0f
                for (x in -radius..radius) sum += src[row + x.coerceIn(0, w - 1)]
                for (x in 0 until w) {
                    tmp[row + x] = sum / window
                    sum += src[row + minOf(w - 1, x + radius + 1)]
                    sum -= src[row + maxOf(0, x - radius)]
                }
            }
            for (x in 0 until w) {
                var sum = 0f
                for (y in -radius..radius) sum += tmp[y.coerceIn(0, h - 1) * w + x]
                for (y in 0 until h) {
                    src[y * w + x] = sum / window
                    sum += tmp[minOf(h - 1, y + radius + 1) * w + x]
                    sum -= tmp[maxOf(0, y - radius) * w + x]
                }
            }
        }
        System.arraycopy(src, 0, data, 0, data.size)
    }

    /** Fade the depth to zero at the frame edge so the shell closes cleanly. */
    private fun edgeFalloff(depth: FloatArray, w: Int, h: Int) {
        val margin = 0.045f
        for (y in 0 until h) {
            val ny = min(y.toFloat() / (h - 1), 1f - y.toFloat() / (h - 1))
            for (x in 0 until w) {
                val nx = min(x.toFloat() / (w - 1), 1f - x.toFloat() / (w - 1))
                val t = (min(nx, ny) / margin).coerceIn(0f, 1f)
                depth[y * w + x] *= t * t * (3f - 2f * t)
            }
        }
    }

    private companion object {
        const val INPUT = 518
        const val MODEL_NAME = "depth-anything-v2-small-q8.onnx"
        const val MODEL_ASSET = "models/depth-anything-v2-small-q8.onnx"
    }
}
