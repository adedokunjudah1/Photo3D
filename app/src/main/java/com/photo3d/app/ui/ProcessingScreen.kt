package com.photo3d.app.ui

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.photo3d.app.data.AppSettings
import com.photo3d.app.data.ModelRepository
import com.photo3d.app.data.PhotogrammetryEngine
import com.photo3d.app.data.ScanException
import com.photo3d.app.data.ScanProgress
import com.photo3d.app.data.ScanReport
import com.photo3d.app.mesh.Mesh
import com.photo3d.app.ui.theme.Pal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * On-device photogrammetry progress screen.
 * Steps: Finding points -> Matching photos -> Building point cloud ->
 *        Building mesh -> Adding color -> ask real height -> save.
 */
@Composable
fun ProcessingScreen(
    photos: List<String>,
    onBack: () -> Unit,
    onOpen: (ModelRepository.SavedModel) -> Unit,
) {
    val context = LocalContext.current
    val settings = remember { AppSettings(context) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val scope = rememberCoroutineScope()

    var progress by remember { mutableStateOf(ScanProgress(1, "Starting...", "Loading OpenCV", 0f)) }
    var error by remember { mutableStateOf<String?>(null) }
    var report by remember { mutableStateOf<ScanReport?>(null) }
    var mesh by remember { mutableStateOf<Mesh?>(null) }
    var heightCm by remember { mutableStateOf("30") }
    var heightError by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val engine = PhotogrammetryEngine(
            maxSide = AppSettings.maxSideFor(settings.photoQuality),
            maxFeatures = AppSettings.featuresFor(settings.photoQuality),
        )
        val result = withContext(Dispatchers.Default) {
            try {
                val pair = engine.process(photos.map { File(it) }) { p ->
                    mainHandler.post { progress = p }
                }
                Result.success(pair)
            } catch (e: ScanException) {
                Result.failure(e)
            } catch (t: Throwable) {
                Result.failure(ScanException("Processing failed: ${t.message ?: t.javaClass.simpleName}"))
            }
        }
        result.onSuccess { (m, r) ->
            mesh = m
            report = r
        }.onFailure { error = it.message ?: "Unknown error" }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Pal.Navy)
            .padding(horizontal = 20.dp, vertical = 12.dp),
    ) {
        TextButton(onClick = { if (!saving) onBack() }) { Text("Back", color = Pal.White) }

        when {
            error != null -> {
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("Could not build the model", color = Pal.Bad, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(14.dp))
                    Text(
                        error ?: "",
                        color = Pal.White,
                        fontSize = 16.sp,
                        textAlign = TextAlign.Center,
                        lineHeight = 23.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Tips: take 9° steps, keep the circle green, use 2 lamps, and go eye level -> high -> low.",
                        color = Pal.TextSecondary,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(24.dp))
                    Button(
                        onClick = onBack,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Pal.Gold, contentColor = Pal.GoldInk),
                    ) { Text("Retake photos", fontWeight = FontWeight.Bold) }
                }
            }

            mesh == null -> {
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("Building 3D model on this phone", color = Pal.White, fontSize = 21.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(8.dp))
                    Text("No server. No internet. ${photos.size} photos.", color = Pal.TextSecondary, fontSize = 13.sp)
                    Spacer(Modifier.height(26.dp))
                    LinearProgressIndicator(
                        progress = { progress.fraction.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(6.dp)),
                        color = Pal.Gold,
                        trackColor = Pal.NavyCard,
                    )
                    Spacer(Modifier.height(18.dp))
                    Text("Step ${progress.step} of 5", color = Pal.Gold, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(progress.title, color = Pal.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(6.dp))
                    Text(progress.detail, color = Pal.TextSecondary, fontSize = 14.sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(24.dp))
                    Text(
                        "1 Find points  2 Match photos  3 Point cloud  4 Mesh  5 Color",
                        color = Pal.TextMuted,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(30.dp))
                    Text(
                        "A 40-photo scan takes a few minutes on a mid-range phone. Keep the app open.",
                        color = Pal.TextMuted,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            else -> {
                val built = mesh ?: return@Column
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                ) {
                    Text("Model ready", color = Pal.Good, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    val r = report
                    if (r != null) {
                        InfoCard(
                            "Photos: ${r.usedPhotos} taken, ${r.matchedPhotos} matched\n" +
                                "Matched points: ${r.inlierMatches}\n" +
                                "3D points: ${r.points}\n" +
                                "Vertices: ${built.vertexCount}, triangles: ${built.triangleCount}",
                        )
                    }
                    Spacer(Modifier.height(18.dp))
                    Text("How tall is real sculpture? e.g. 30cm", color = Pal.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "This sets the true size for casting. It is saved in the model metadata. Units are stored in millimetres.",
                        color = Pal.TextSecondary,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = heightCm,
                        onValueChange = { value ->
                            heightCm = value.filter { it.isDigit() || it == '.' || it == ',' }.take(7).replace(',', '.')
                            heightError = null
                        },
                        label = { Text("Real height in cm") },
                        suffix = { Text("cm") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (heightError != null) {
                        Text(heightError ?: "", color = Pal.Bad, fontSize = 13.sp)
                    }
                    Spacer(Modifier.height(18.dp))
                    Button(
                        onClick = {
                            val cm = heightCm.toFloatOrNull()
                            if (cm == null || cm <= 0f || cm > 2000f) {
                                heightError = "Enter a height between 0.1 and 2000 cm."
                                return@Button
                            }
                            saving = true
                            scope.launch {
                                val model = withContext(Dispatchers.IO) {
                                    try {
                                        Result.success(ModelRepository.exportScan(context, built, heightMm = cm * 10f, baseName = "scan"))
                                    } catch (t: Throwable) {
                                        Result.failure(t)
                                    }
                                }
                                saving = false
                                model.onSuccess { onOpen(it) }.onFailure {
                                    heightError = "Export failed: ${it.message ?: "unknown error"}"
                                }
                            }
                        },
                        enabled = !saving,
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Pal.Gold, contentColor = Pal.GoldInk),
                    ) {
                        Text(if (saving) "Saving OBJ + STL + GLB..." else "Set Size & Save 3D Model", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Exports OBJ + STL + GLB to /Photo3D/exports/ and opens the viewer.",
                        color = Pal.TextMuted,
                        fontSize = 12.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onBack,
                        enabled = !saving,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) { Text("Discard and retake", color = Pal.White) }
                    Spacer(Modifier.height(20.dp))
                }
            }
        }
    }
}
