package com.photo3d.app.ui

import android.content.Context
import android.graphics.BitmapFactory
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.suspendCancellableCoroutine
import org.opencv.core.Mat
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.max

/** Photo checks, shutter helper and CameraX binding for the scan screen. */
// ------------------------------------------------------------ helpers

internal data class PhotoVerdict(
    val ok: Boolean,
    val message: String,
    val descriptors: Mat?,
    val overlap: Float,
    val blur: Double,
    val light: Double,
)

/** Blur (Laplacian variance < 100), light (< 45 is too dark) and overlap (< 60%). */
internal fun checkPhoto(file: File, hasPrevious: Boolean, previous: Mat?): PhotoVerdict {
    val bitmap = BitmapFactory.decodeFile(file.absolutePath)
        ?: return PhotoVerdict(false, "Photo could not be read. Retake.", null, 0f, 0.0, 0.0)
    val longSide = max(bitmap.width, bitmap.height)
    val small = if (longSide > 480) {
        val scale = 480f / longSide
        val scaled = android.graphics.Bitmap.createScaledBitmap(
            bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1), true,
        )
        bitmap.recycle()
        scaled
    } else bitmap

    val blur = CaptureAnalyzer.blurVariance(small)
    if (blur < 100.0) {
        small.recycle()
        return PhotoVerdict(false, "Blurry, retake", null, 0f, blur, 0.0)
    }
    val light = CaptureAnalyzer.meanLight(small)
    if (light < 45.0) {
        small.recycle()
        return PhotoVerdict(false, "Add light - Use 2 lamps, one left and one right", null, 0f, blur, light)
    }
    val desc = CaptureAnalyzer.descriptors(small)
    small.recycle()
    val overlap = if (hasPrevious && previous != null && desc != null) CaptureAnalyzer.overlap(previous, desc) else 1f
    if (hasPrevious && overlap < 0.6f) {
        return PhotoVerdict(false, "Too fast! Go back a little, take again", null, overlap, blur, light)
    }
    return PhotoVerdict(true, "OK", desc, overlap, blur, light)
}

internal suspend fun takePhoto(capture: ImageCapture, file: File, executor: java.util.concurrent.Executor): Boolean =
    suspendCancellableCoroutine { cont ->
        try {
            capture.takePicture(
                ImageCapture.OutputFileOptions.Builder(file).build(),
                executor,
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onError(exception: ImageCaptureException) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
            )
        } catch (_: Throwable) {
            if (cont.isActive) cont.resume(false)
        }
    }

internal class ScanCamera(private val context: Context) {
    @Volatile
    var imageCapture: ImageCapture? = null
    private var provider: ProcessCameraProvider? = null

    fun bind(
        owner: LifecycleOwner,
        previewView: PreviewView,
        onCoverage: (Float) -> Unit,
        onError: (String) -> Unit,
    ) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                val p = future.get()
                provider = p
                val preview = Preview.Builder().build()
                preview.setSurfaceProvider(previewView.surfaceProvider)
                val capture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .build()
                imageCapture = capture
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(ContextCompat.getMainExecutor(context)) { proxy: ImageProxy ->
                    try {
                        if (proxy.planes.isNotEmpty()) {
                            val plane = proxy.planes[0]
                            val cov = CaptureAnalyzer.coverageFromY(plane.buffer, proxy.width, proxy.height, plane.rowStride)
                            onCoverage(cov)
                        }
                    } catch (_: Throwable) {
                    } finally {
                        proxy.close()
                    }
                }
                p.unbindAll()
                p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture, analysis)
            } catch (t: Throwable) {
                onError("Camera could not start: ${t.message ?: "unknown error"}")
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun unbind() {
        try {
            provider?.unbindAll()
        } catch (_: Throwable) {
        }
        provider = null
        imageCapture = null
    }
}

