package com.photo3d.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.photo3d.app.data.AppSettings
import com.photo3d.app.data.DemoPhotos
import com.photo3d.app.ui.theme.Pal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import org.opencv.core.Mat
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/**
 * 40-photo capture screen.
 *
 * AUTO: the gyroscope/compass (rotation vector sensor) detects each 9° turn and
 * takes the photo. MANUAL: the user taps the shutter.
 * Every photo passes the blur, light and overlap checks before it is kept.
 */
@Composable
fun ScanScreen(
    startWithDemo: Boolean,
    onBack: () -> Unit,
    onFinish: (List<String>) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val settings = remember { AppSettings(context) }
    val scope = rememberCoroutineScope()
    val mainExecutor = remember { ContextCompat.getMainExecutor(context) }
    val scanDir = remember { File(context.filesDir, "scans/scan_${System.currentTimeMillis()}").apply { mkdirs() } }

    val photos = remember { mutableStateListOf<File>() }
    var autoMode by remember { mutableStateOf(settings.autoCapture) }
    var angleDeg by remember { mutableStateOf(0) }
    var elevationDeg by remember { mutableStateOf(0f) }
    var coverage by remember { mutableStateOf(0f) }
    var message by remember { mutableStateOf("") }
    var messageIsError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var demoBusy by remember { mutableStateOf(false) }
    var batteryLow by remember { mutableStateOf(false) }
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val lastDescriptors = remember { mutableStateOf<Mat?>(null) }
    val camera = remember { ScanCamera(context) }
    val previewView = remember {
        PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
    }

    // Refs for the sensor listener, so it always reads the newest state.
    val captureRef = remember { AtomicReference<() -> Unit>({}) }
    val autoRef = remember { AtomicReference(autoMode) }
    val coverageRef = remember { AtomicReference(0f) }
    val busyRef = remember { AtomicReference(false) }
    val countRef = remember { AtomicReference(0) }
    val messageRef = remember { AtomicReference<(String, Boolean) -> Unit>({ _, _ -> }) }
    SideEffect {
        autoRef.set(autoMode)
        coverageRef.set(coverage)
        busyRef.set(busy)
        countRef.set(photos.size)
        messageRef.set { text, error -> message = text; messageIsError = error }
    }

    val hint = CaptureAnalyzer.hintFor(coverage)
    val guideText = when {
        photos.size < 16 -> "Walk slowly around - EYE LEVEL - Keep sculpture in circle"
        photos.size < 28 -> "Now go HIGHER - Hold phone 45° up, look down"
        else -> "Now go LOW - Kneel, hold phone 45° down, look up"
    }

    fun captureNow() {
        if (busy || photos.size >= 40) return
        val capture = camera.imageCapture
        if (capture == null) {
            message = "Camera is not ready yet"
            messageIsError = true
            return
        }
        busy = true
        scope.launch {
            val file = File(scanDir, "photo_%02d.jpg".format(photos.size + 1))
            val saved = takePhoto(capture, file, mainExecutor)
            if (!saved || !file.exists() || file.length() < 1000) {
                if (file.exists()) file.delete()
                message = "Photo failed. Tap again."
                messageIsError = true
                busy = false
                return@launch
            }
            val hasPrevious = photos.isNotEmpty()
            val previous = lastDescriptors.value
            val verdict = withContext(Dispatchers.IO) {
                try {
                    checkPhoto(file, hasPrevious, previous)
                } catch (t: Throwable) {
                    PhotoVerdict(false, "Photo check failed: ${t.message ?: "unknown"}", null, 0f, 0.0, 0.0)
                }
            }
            if (verdict.ok) {
                lastDescriptors.value = verdict.descriptors
                photos.add(file)
                message = "Photo ${photos.size} saved"
                messageIsError = false
            } else {
                file.delete()
                message = verdict.message
                messageIsError = true
            }
            busy = false
        }
    }
    captureRef.set { captureNow() }

    // ---------------------------------------------------------- demo photos
    LaunchedEffect(startWithDemo) {
        if (startWithDemo && photos.isEmpty()) {
            demoBusy = true
            message = "Drawing 40 test photos..."
            messageIsError = false
            val files = withContext(Dispatchers.Default) { DemoPhotos.generate(context) }
            photos.clear()
            photos.addAll(files)
            demoBusy = false
            message = "40 demo photos ready. Tap Build 3D Model."
            messageIsError = false
        }
    }

    // ---------------------------------------------------------- camera
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPermission = granted
        if (!granted) {
            message = "Camera permission is needed for a scan. You can still use the demo photos."
            messageIsError = true
        }
    }
    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }
    CameraSession(
        hasPermission = hasPermission,
        owner = lifecycleOwner,
        previewView = previewView,
        camera = camera,
        onCoverage = { cov -> coverage = cov },
        onError = { err -> message = err; messageIsError = true },
    )

    BatteryWatcher { low -> batteryLow = low }

    TurnSensor(
        hasPermission = hasPermission,
        autoMode = autoMode,
        busy = busy,
        photoCount = photos.size,
        coverage = coverage,
        onAngle = { angleDeg = it },
        onElevation = { elevationDeg = it },
        onAutoCapture = { captureRef.get().invoke() },
        onMessage = { text, err -> message = text; messageIsError = err },
    )

    // ---------------------------------------------------------- UI
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (hasPermission) {
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
        } else {
            Column(
                modifier = Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Camera permission is needed to scan.", color = Pal.White, fontSize = 16.sp, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) { Text("Allow camera") }
            }
        }

        GuideCanvas(hint = hint, modifier = Modifier.fillMaxSize().padding(top = 80.dp, bottom = 300.dp))

        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0x990A1A3A))
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text("Back", color = Pal.White) }
            ProgressRing(count = photos.size, total = 40, modifier = Modifier.padding(horizontal = 6.dp))
            Column(modifier = Modifier.padding(start = 10.dp).weight(1f)) {
                Text("Angle: ${angleDeg}°", color = Pal.Gold, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                if (batteryLow) {
                    Text("Battery low - charge before scanning", color = Pal.Warn, fontSize = 12.sp)
                }
                Text("${photos.size} / 40 photos", color = Pal.TextSecondary, fontSize = 12.sp)
            }
        }

        // Bottom controls
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color(0xCC061127))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            GuideBanner(
                guideText = guideText,
                message = if (busy || demoBusy) "Checking photo..." else message,
                isError = messageIsError && !busy && !demoBusy,
                hint = hint,
            )
            Spacer(Modifier.height(8.dp))
            AngleDots(elevationDeg = elevationDeg)
            ThumbnailRow(photos = photos, onDelete = { file ->
                photos.remove(file)
                lastDescriptors.value = null
                message = "Photo removed"
                messageIsError = false
            })
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                ModeChip(text = "AUTO", selected = autoMode) {
                    autoMode = true
                    settings.autoCapture = true
                    message = "AUTO: turn 9° and the phone takes the photo"
                    messageIsError = false
                }
                ShutterButton(
                    enabled = hasPermission && !busy && !demoBusy && photos.size < 40,
                    onClick = { captureNow() },
                )
                ModeChip(text = "MANUAL", selected = !autoMode) {
                    autoMode = false
                    settings.autoCapture = false
                    message = "MANUAL: tap the gold button for each photo"
                    messageIsError = false
                }
            }
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { onFinish(photos.map { it.absolutePath }) },
                enabled = photos.size >= 12 && !busy && !demoBusy,
                modifier = Modifier.fillMaxWidth().height(54.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Pal.Gold, contentColor = Pal.GoldInk),
            ) {
                Text(
                    if (photos.size >= 40) "Build 3D Model (40 Photos)" else "Build 3D Model (${photos.size} Photos)",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            if (photos.size < 12) {
                Text(
                    "Need at least 12 photos. 40 photos give the best cast. Demo button on Home gives 40 test photos.",
                    color = Pal.TextMuted,
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                )
            }
            if (photos.isEmpty() && !demoBusy) {
                Text(
                    "Tip: tap 'Demo: 40 test photos' on Home to test without a sculpture.",
                    color = Pal.TextMuted,
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                )
            }
        }
    }
}
