package com.photo3d.app.ui

import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.photo3d.app.depth.DepthEstimator
import com.photo3d.app.export.Exporter
import com.photo3d.app.image.ImageLoader
import com.photo3d.app.mesh.DepthMap
import com.photo3d.app.mesh.Mesh
import com.photo3d.app.mesh.MeshBuilder
import com.photo3d.app.render.GlViewer
import com.photo3d.app.ui.theme.Accent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private class Sculpt(val photo: Bitmap, val depth: DepthMap, val texture: Bitmap)

@Composable
fun Photo3DScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var sculpt by remember { mutableStateOf<Sculpt?>(null) }
    var mesh by remember { mutableStateOf<Mesh?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableFloatStateOf(-1f) }
    var strength by remember { mutableFloatStateOf(1f) }
    var spin by remember { mutableFloatStateOf(0.8f) }
    var clayMode by remember { mutableStateOf(true) }
    var pedestal by remember { mutableStateOf(true) }
    var viewer by remember { mutableStateOf<GlViewer?>(null) }
    var depthLabel by remember { mutableStateOf("") }

    // Keep the estimator for the life of the screen so the model is loaded once.
    val estimator = remember { DepthEstimator(context.applicationContext) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    fun say(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri == null || busy != null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = "Reading photo…"
            progress = -1f
            try {
                val result = withContext(Dispatchers.Default) {
                    val photo = ImageLoader.load(context, uri)
                    val depth = estimator.estimate(photo) { step, value ->
                        mainHandler.post {
                            busy = step
                            progress = value ?: -1f
                        }
                    }
                    Sculpt(photo, depth, ImageLoader.texture(photo))
                }
                busy = "Sculpting…"
                sculpt = result
                depthLabel = result.depth.mode
            } catch (t: Throwable) {
                say(t.message ?: "Could not read that photo.")
            } finally {
                busy = null
                progress = -1f
            }
        }
    }

    // Rebuild the mesh when the shape settings change.
    LaunchedEffect(sculpt, strength, pedestal) {
        val current = sculpt ?: return@LaunchedEffect
        delay(90)
        val built = withContext(Dispatchers.Default) {
            MeshBuilder.build(current.depth, strength, pedestal)
        }
        mesh = built
        viewer?.setMesh(built, current.texture)
    }

    LaunchedEffect(spin) { viewer?.setSpin(spin) }
    LaunchedEffect(clayMode) { viewer?.setSculpted(clayMode) }

    val saveObj = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
        val current = sculpt
        val currentMesh = mesh
        if (uri != null && current != null && currentMesh != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            Exporter.writeObjZip(out, currentMesh, current.texture)
                        } ?: error("Could not write the file.")
                    }
                    say("Saved OBJ set (ZIP)")
                } catch (t: Throwable) {
                    say(t.message ?: "Export failed.")
                }
            }
        }
    }

    val saveStl = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("model/stl")) { uri: Uri? ->
        val currentMesh = mesh
        if (uri != null && currentMesh != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            Exporter.writeStl(out, currentMesh)
                        } ?: error("Could not write the file.")
                    }
                    say("Saved STL model")
                } catch (t: Throwable) {
                    say(t.message ?: "Export failed.")
                }
            }
        }
    }

    val savePng = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri: Uri? ->
        val current = viewer
        if (uri != null && current != null) {
            current.capture { bitmap ->
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            context.contentResolver.openOutputStream(uri)?.use { out ->
                                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                            } ?: error("Could not write the file.")
                        }
                        say("Saved image")
                    } catch (t: Throwable) {
                        say(t.message ?: "Save failed.")
                    }
                }
            }
        }
    }

    fun stamp(): String = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0B0E)),
    ) {
        AndroidView(
            factory = { ctx ->
                GlViewer(ctx).also { gl ->
                    viewer = gl
                    gl.setSpin(spin)
                    gl.setSculpted(clayMode)
                    mesh?.let { gl.setMesh(it, sculpt?.texture) }
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars)
                .padding(horizontal = 16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Photo3D", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    Text(
                        if (sculpt == null) "Photo to sculpture" else depthLabel,
                        fontSize = 12.sp,
                        color = Color(0xFF9AA5B1),
                    )
                }
                if (sculpt != null) {
                    TextButton(onClick = {
                        sculpt = null
                        mesh = null
                        depthLabel = ""
                        viewer?.clearMesh()
                    }) {
                        Text("New photo", color = Accent, fontSize = 13.sp)
                    }
                }
            }

            Spacer(Modifier.weight(1f))

            if (sculpt == null && busy == null) {
                EmptyState(onPick = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                })
                Spacer(Modifier.height(28.dp))
            }

            if (sculpt != null) {
                Controls(
                    clayMode = clayMode,
                    onClayMode = { clayMode = it; viewer?.setSculpted(it) },
                    strength = strength,
                    onStrength = { strength = it },
                    spin = spin,
                    onSpin = { spin = it; viewer?.setSpin(it) },
                    pedestal = pedestal,
                    onPedestal = { pedestal = it },
                    onReset = { viewer?.resetView() },
                    onSaveImage = { savePng.launch("photo3d-${stamp()}.png") },
                    onExportObj = { saveObj.launch("photo3d-${stamp()}.zip") },
                    onExportStl = { saveStl.launch("photo3d-${stamp()}.stl") },
                    onNewPhoto = {
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                )
            }

            Spacer(Modifier.height(12.dp))
        }

        if (busy != null) {
            Surface(color = Color(0xE60A0B0E), modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator(color = Accent, strokeWidth = 3.dp)
                    Spacer(Modifier.height(18.dp))
                    Text(busy ?: "", color = Color.White, fontSize = 15.sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(14.dp))
                    if (progress >= 0f) {
                        LinearProgressIndicator(
                            progress = { progress },
                            color = Accent,
                            modifier = Modifier.width(200.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyState(onPick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "Turn any photo into a solid 3D figure.",
            color = Color.White,
            fontSize = 24.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "The photo is shaped into a sculpture you can turn, then export as OBJ or STL.",
            color = Color(0xFF9AA5B1),
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(22.dp))
        Button(
            onClick = onPick,
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color(0xFF06251B)),
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            Text("Choose a photo", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "JPG, PNG or WebP. Everything stays on your phone.",
            color = Color(0xFF77828E),
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Controls(
    clayMode: Boolean,
    onClayMode: (Boolean) -> Unit,
    strength: Float,
    onStrength: (Float) -> Unit,
    spin: Float,
    onSpin: (Float) -> Unit,
    pedestal: Boolean,
    onPedestal: (Boolean) -> Unit,
    onReset: () -> Unit,
    onSaveImage: () -> Unit,
    onExportObj: () -> Unit,
    onExportStl: () -> Unit,
    onNewPhoto: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = Color(0xF216191F),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Choice(label = "Sculpture", selected = clayMode, onClick = { onClayMode(true) })
                Choice(label = "Photo", selected = !clayMode, onClick = { onClayMode(false) })
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onReset) {
                    Text("Reset view", color = Color(0xFFC4CDD6), fontSize = 12.sp)
                }
            }

            LabeledSlider(
                label = "Depth",
                value = strength,
                range = 0.2f..2.6f,
                output = String.format(Locale.US, "%.1f×", strength),
                onChange = onStrength,
            )
            LabeledSlider(
                label = "Spin",
                value = spin,
                range = 0f..3f,
                output = String.format(Locale.US, "%.1f×", spin),
                onChange = onSpin,
            )

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Choice(label = "Plinth", selected = pedestal, onClick = { onPedestal(!pedestal) })
                Spacer(Modifier.weight(1f))
                Text("Drag to turn · pinch to zoom", color = Color(0xFF6F7A86), fontSize = 11.sp)
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onExportObj,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                ) { Text("OBJ", fontSize = 13.sp) }
                OutlinedButton(
                    onClick = onExportStl,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                ) { Text("STL", fontSize = 13.sp) }
                Button(
                    onClick = onSaveImage,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color(0xFF06251B)),
                ) { Text("Save", fontSize = 13.sp) }
            }

            TextButton(onClick = onNewPhoto, modifier = Modifier.fillMaxWidth()) {
                Text("Use another photo", color = Color(0xFF9AA5B1), fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(30.dp),
        color = if (selected) Color(0xFF263230) else Color(0xFF1B1F26),
        modifier = Modifier
            .height(30.dp)
            .width(96.dp)
            .clip(RoundedCornerShape(30.dp))
            .clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                label,
                color = if (selected) Accent else Color(0xFF9AA5B1),
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            )
        }
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    output: String,
    onChange: (Float) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = Color(0xFFC4CDD6), fontSize = 13.sp)
        Spacer(Modifier.weight(1f))
        Text(output, color = Color(0xFF7EF0C4), fontSize = 12.sp)
    }
    Slider(
        value = value,
        onValueChange = onChange,
        valueRange = range,
        colors = androidx.compose.material3.SliderDefaults.colors(
            thumbColor = Accent,
            activeTrackColor = Accent,
            inactiveTrackColor = Color(0xFF2A3038),
        ),
    )
}
