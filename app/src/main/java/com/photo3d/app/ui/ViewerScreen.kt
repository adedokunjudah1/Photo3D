package com.photo3d.app.ui

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.photo3d.app.data.ModelRepository
import com.photo3d.app.mesh.Mesh
import com.photo3d.app.mesh.MeshOps
import com.photo3d.app.render.GlViewer
import com.photo3d.app.render.Materials
import com.photo3d.app.ui.theme.Pal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.sqrt

/**
 * Model viewer: rotate, zoom, wireframe toggle, measure tool (2 taps) and export/share.
 * Uses the offline OpenGL ES 3 viewer (no internet, no Filament download needed).
 */
@Composable
fun ViewerScreen(path: String, notice: String?, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val file = remember(path) { File(path) }

    val saved = remember(path) { ModelRepository.list(context).firstOrNull { it.file.absolutePath == path } }
    val kind = saved?.kind ?: ModelRepository.KIND_SCAN
    val heightMm = saved?.heightMm ?: 0f

    var displayMesh by remember { mutableStateOf<Mesh?>(null) }
    var heightUnits by remember { mutableStateOf(1f) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var viewer by remember { mutableStateOf<GlViewer?>(null) }

    var wireframe by remember { mutableStateOf(false) }
    var measuring by remember { mutableStateOf(false) }
    var turntable by remember { mutableStateOf(true) }
    var info by remember { mutableStateOf(notice ?: "") }
    val points = remember { mutableStateListOf<FloatArray>() }

    LaunchedEffect(path) {
        val loaded = withContext(Dispatchers.IO) {
            try {
                Result.success(ModelRepository.loadModel(file))
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }
        loaded.onSuccess { mesh ->
            // The viewer expects a unit-size model. Keep the height so the measure tool can convert to cm.
            val display = MeshOps.normalize(mesh)
            val b = display.bounds()
            heightUnits = (b[4] - b[1]).coerceAtLeast(1e-5f)
            displayMesh = display
            viewer?.setMesh(display)
            viewer?.setMaterial(Materials[0])
        }.onFailure {
            loadError = "Could not load model: ${it.message ?: it.javaClass.simpleName}"
        }
    }

    DisposableEffect(viewer, measuring) {
        val v = viewer
        if (v != null) {
            v.setWireframe(wireframe)
            v.setTurntable(if (turntable) 0.30f else 0f)
            v.setMeasureMode(measuring) { hit ->
                mainHandler.post {
                    if (points.size >= 2) points.clear()
                    points.add(hit)
                    if (points.size == 2) {
                        val a = points[0]
                        val b = points[1]
                        val dist = sqrt(
                            (a[0] - b[0]) * (a[0] - b[0]) +
                                (a[1] - b[1]) * (a[1] - b[1]) +
                                (a[2] - b[2]) * (a[2] - b[2])
                        )
                        info = if (heightMm > 0f) {
                            String.format(Locale.US, "Measured distance: %.2f cm", dist * heightMm / heightUnits / 10f)
                        } else {
                            "This AI idea has no real size. Measure works on scans."
                        }
                    } else {
                        info = "Tap a second point to measure"
                    }
                }
            }
        }
        onDispose { }
    }

    Box(modifier = Modifier.fillMaxSize().background(Pal.NavyDeep)) {
        if (loadError != null) {
            Column(
                modifier = Modifier.fillMaxSize().padding(28.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(loadError ?: "", color = Pal.Bad, fontSize = 16.sp, textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                Button(onClick = onBack) { Text("Back") }
            }
        } else {
            AndroidView(
                factory = { ctx ->
                    GlViewer(ctx).also { v ->
                        viewer = v
                        v.setMesh(displayMesh)
                        v.setMaterial(Materials[0])
                        v.setTurntable(if (turntable) 0.30f else 0f)
                        v.setWireframe(wireframe)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0x990A1A3A))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text("Back", color = Pal.White) }
            Column(modifier = Modifier.weight(1f)) {
                Text(file.nameWithoutExtension, color = Pal.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                val size = if (heightMm > 0f) String.format(Locale.US, "Real height: %.1f cm", heightMm / 10f) else "AI idea - no real size"
                Text(size, color = Pal.Gold, fontSize = 12.sp)
            }
        }

        // Bottom panel
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color(0xCC061127))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            if (kind == ModelRepository.KIND_IDEA) {
                Text(
                    "AI Guess - Not accurate for casting - Use as idea, fix by hand",
                    color = Pal.Warn,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                )
            }
            if (info.isNotEmpty()) {
                Text(
                    info,
                    color = Pal.Gold,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ViewerChip("Wireframe", wireframe, Modifier.weight(1f)) {
                    wireframe = !wireframe
                    viewer?.setWireframe(wireframe)
                }
                ViewerChip("Measure", measuring, Modifier.weight(1f)) {
                    measuring = !measuring
                    points.clear()
                    info = if (measuring) "Measure: tap 2 points on the model" else ""
                    viewer?.setMeasureMode(measuring) { hit ->
                        mainHandler.post {
                            if (points.size >= 2) points.clear()
                            points.add(hit)
                            if (points.size == 2) {
                                val a = points[0]
                                val b = points[1]
                                val dist = sqrt(
                                    (a[0] - b[0]) * (a[0] - b[0]) +
                                        (a[1] - b[1]) * (a[1] - b[1]) +
                                        (a[2] - b[2]) * (a[2] - b[2])
                                )
                                info = if (heightMm > 0f) {
                                    String.format(Locale.US, "Measured distance: %.2f cm", dist * heightMm / heightUnits / 10f)
                                } else {
                                    "This AI idea has no real size. Measure works on scans."
                                }
                            } else {
                                info = "Tap a second point to measure"
                            }
                        }
                    }
                }
                ViewerChip("Turn", turntable, Modifier.weight(1f)) {
                    turntable = !turntable
                    viewer?.setTurntable(if (turntable) 0.30f else 0f)
                }
                ViewerChip("Reset", false, Modifier.weight(1f)) {
                    viewer?.resetView()
                }
            }
            Spacer(Modifier.height(8.dp))

            val objFile = ModelRepository.sibling(file, "obj")
            val stlFile = ModelRepository.sibling(file, "stl")
            if (kind == ModelRepository.KIND_SCAN && objFile.exists() && stlFile.exists()) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ShareButton("Share OBJ", Modifier.weight(1f)) {
                        try {
                            context.startActivity(ModelRepository.shareIntent(context, objFile))
                        } catch (t: Throwable) {
                            info = "Share failed: ${t.message ?: "no app"}"
                        }
                    }
                    ShareButton("Share STL", Modifier.weight(1f)) {
                        try {
                            context.startActivity(ModelRepository.shareIntent(context, stlFile))
                        } catch (t: Throwable) {
                            info = "Share failed: ${t.message ?: "no app"}"
                        }
                    }
                    ShareButton("Share GLB", Modifier.weight(1f)) {
                        try {
                            context.startActivity(ModelRepository.shareIntent(context, file))
                        } catch (t: Throwable) {
                            info = "Share failed: ${t.message ?: "no app"}"
                        }
                    }
                }
            } else {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ShareButton("Share GLB", Modifier.weight(1f)) {
                        try {
                            context.startActivity(ModelRepository.shareIntent(context, file))
                        } catch (t: Throwable) {
                            info = "Share failed: ${t.message ?: "no app"}"
                        }
                    }
                    if (kind == ModelRepository.KIND_IDEA) {
                        ShareButton("Send to Sculpt Reference", Modifier.weight(1.4f)) {
                            viewer?.capture { bitmap ->
                                scope.launch {
                                    val savedRef = withContext(Dispatchers.IO) {
                                        try {
                                            ModelRepository.saveReference(context, bitmap, "reference")
                                        } catch (t: Throwable) {
                                            null
                                        }
                                    }
                                    info = if (savedRef != null) "Reference image saved to /Photo3D/exports/" else "Could not save reference image"
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewerChip(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .height(42.dp)
            .background(if (selected) Pal.Gold else Pal.NavyCard, RoundedCornerShape(12.dp))
            .border(1.dp, if (selected) Pal.Gold else Pal.Stroke, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (selected) Pal.GoldInk else Pal.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun ShareButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(44.dp),
        shape = RoundedCornerShape(12.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp),
    ) {
        Text(text, color = Pal.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}
