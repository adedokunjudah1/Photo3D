package com.photo3d.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.photo3d.app.depth.DepthEngine
import com.photo3d.app.export.Exporter
import com.photo3d.app.image.ImageLoader
import com.photo3d.app.image.PhotoImportError
import com.photo3d.app.mesh.DepthMap
import com.photo3d.app.mesh.Mesh
import com.photo3d.app.mesh.MeshBuilder
import com.photo3d.app.render.GlViewer
import com.photo3d.app.ui.theme.Pal
import com.photo3d.app.ui.theme.Photo3DTypography
import com.photo3d.app.ui.theme.Radii
import com.photo3d.app.ui.theme.Sizes
import com.photo3d.app.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private class Sculpt(val photo: Bitmap, val depth: DepthMap, val texture: Bitmap)

/** Clay finishes the user can pick from. */
private class ClayPreset(val name: String, val color: Color)

private val ClayPresets = listOf(
    ClayPreset("Ivory", Color(0xFFEDE6D6)),
    ClayPreset("Sand", Color(0xFFD9BF93)),
    ClayPreset("Terracotta", Color(0xFFC87A57)),
    ClayPreset("Rose", Color(0xFFCB94A0)),
    ClayPreset("Jade", Color(0xFF7FA992)),
    ClayPreset("Slate", Color(0xFF818C9B)),
    ClayPreset("Bronze", Color(0xFFA07C45)),
)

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
    var clayIndex by remember { mutableIntStateOf(0) }
    var pedestal by remember { mutableStateOf(true) }
    var toolsExpanded by remember { mutableStateOf(true) }
    var viewer by remember { mutableStateOf<GlViewer?>(null) }
    var depthLabel by remember { mutableStateOf("") }
    // Full text of the last failure, shown in a dialog so the cause is never hidden.
    var failure by remember { mutableStateOf<String?>(null) }

    // One engine for the whole app; the model is loaded once.
    val estimator = remember { DepthEngine.of(context) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    fun say(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    val importPhoto: (Uri?) -> Unit = { uri ->
        if (uri != null && busy == null) {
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
                    failure = PhotoImportError.describe(context, uri, t)
                } finally {
                    busy = null
                    progress = -1f
                }
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        importPhoto(uri)
    }
    // Second way in: any file manager or gallery, for phones where the picker fails.
    val browser = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        importPhoto(uri)
    }

    fun choosePhoto() {
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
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
    LaunchedEffect(clayIndex) {
        val c = ClayPresets[clayIndex].color
        viewer?.setClayColor(c.red, c.green, c.blue)
    }

    val saveObj = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
        val current = sculpt
        val currentMesh = mesh
        if (uri != null && current != null && currentMesh != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            val c = ClayPresets[clayIndex].color
                            Exporter.writeObjZip(
                                out,
                                currentMesh,
                                current.texture,
                                floatArrayOf(c.red, c.green, c.blue),
                            )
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
            .background(Pal.Bg),
    ) {
        AndroidView(
            factory = { ctx ->
                GlViewer(ctx).also { gl ->
                    viewer = gl
                    val c = ClayPresets[clayIndex].color
                    gl.setClayColor(c.red, c.green, c.blue)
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
                .padding(horizontal = Space.l),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = Space.m),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Photo3D",
                        style = MaterialTheme.typography.titleLarge,
                        color = Pal.TextPrimary,
                    )
                    Text(
                        if (sculpt == null) "Photo to sculpture" else depthLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = Pal.TextSecondary,
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            if (sculpt == null && busy == null) {
                EmptyState(onPick = { choosePhoto() }, onBrowse = { browser.launch("image/*") })
                Spacer(Modifier.height(Space.xl))
            }

            if (sculpt != null) {
                Controls(
                    clayMode = clayMode,
                    onClayMode = { clayMode = it; viewer?.setSculpted(it) },
                    clayIndex = clayIndex,
                    onClayIndex = { clayIndex = it },
                    strength = strength,
                    onStrength = { strength = it },
                    spin = spin,
                    onSpin = { spin = it; viewer?.setSpin(it) },
                    pedestal = pedestal,
                    onPedestal = { pedestal = it },
                    expanded = toolsExpanded,
                    onExpanded = { toolsExpanded = it },
                    onReset = { viewer?.resetView() },
                    onSaveImage = { savePng.launch("photo3d-${stamp()}.png") },
                    onExportObj = { saveObj.launch("photo3d-${stamp()}.zip") },
                    onExportStl = { saveStl.launch("photo3d-${stamp()}.stl") },
                    onNewPhoto = {
                        sculpt = null
                        mesh = null
                        depthLabel = ""
                        viewer?.clearMesh()
                        choosePhoto()
                    },
                )
            }

            Spacer(Modifier.height(Space.m))
        }

        failure?.let { text ->
            AlertDialog(
                onDismissRequest = { failure = null },
                containerColor = Pal.Panel,
                title = {
                    Text(
                        "Photo import failed",
                        style = MaterialTheme.typography.titleMedium,
                        color = Pal.TextPrimary,
                    )
                },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(
                            "This is the real reason. Send this text if you need help.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Pal.TextSecondary,
                        )
                        Spacer(Modifier.height(Space.m))
                        Text(
                            text,
                            style = MaterialTheme.typography.bodySmall,
                            color = Pal.TextPrimary,
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            copyToClipboard(context, text)
                            failure = null
                            say("Error text copied")
                        },
                        modifier = Modifier.heightIn(min = Sizes.touch),
                    ) { Text("Copy") }
                },
                dismissButton = {
                    TextButton(
                        onClick = { failure = null },
                        modifier = Modifier.heightIn(min = Sizes.touch),
                    ) { Text("Close") }
                },
            )
        }

        if (busy != null) {
            Surface(color = Color(0xE60A0B0E), modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(Space.xxl),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator(color = Pal.Accent, strokeWidth = 3.dp)
                    Spacer(Modifier.height(Space.l))
                    Text(
                        busy ?: "",
                        style = MaterialTheme.typography.labelLarge,
                        color = Pal.TextPrimary,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(Space.m))
                    if (progress >= 0f) {
                        LinearProgressIndicator(
                            progress = { progress },
                            color = Pal.Accent,
                            modifier = Modifier.width(200.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("Photo3D error", text))
}

@Composable
private fun EmptyState(onPick: () -> Unit, onBrowse: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "Turn any photo into a solid 3D figure.",
            style = Photo3DTypography.displaySmall,
            color = Pal.TextPrimary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(Space.s))
        Text(
            "The photo is shaped into a sculpture you can turn, then export as OBJ or STL.",
            style = MaterialTheme.typography.bodyMedium,
            color = Pal.TextSecondary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(Space.xl))

        Button(
            onClick = onPick,
            shape = Radii.button,
            colors = ButtonDefaults.buttonColors(
                containerColor = Pal.Accent,
                contentColor = Pal.AccentInk,
            ),
            modifier = Modifier.fillMaxWidth().height(Sizes.button),
        ) {
            Text("Choose a photo", style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(Space.xs))
        TextButton(
            onClick = onBrowse,
            modifier = Modifier.heightIn(min = Sizes.touch),
        ) {
            Text(
                "Browse files instead",
                style = MaterialTheme.typography.labelMedium,
                color = Pal.TextSecondary,
            )
        }
        Text(
            "JPG, PNG or WebP. Everything stays on your phone.",
            style = MaterialTheme.typography.bodySmall,
            color = Pal.TextMuted,
            textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(Space.l))
        Abilities()
    }
}

/** Short list of what the app does, shown on the start screen. */
@Composable
private fun Abilities() {
    Surface(
        shape = Radii.panel,
        color = Pal.Panel,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(Space.l)) {
            Text(
                "What this app does",
                style = MaterialTheme.typography.titleMedium,
                color = Pal.TextPrimary,
            )
            Spacer(Modifier.height(Space.m))
            Ability("Sculpts a solid figure", "The photo gets depth, a closed back and a museum base, so it is a model, not a flat picture.")
            Ability("Pick a clay colour", "Ivory, sand, terracotta, rose, jade, slate or bronze. Or keep the photo on the surface.")
            Ability("Turn and zoom", "Drag to turn the figure. Pinch to zoom. It also spins by itself.")
            Ability("Export OBJ, STL, PNG", "Open the model in Blender, print it in 3D, or save a picture.")
        }
    }
}

@Composable
private fun Ability(title: String, body: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = Space.xs),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 4.dp)
                .size(8.dp)
                .background(Pal.Accent, Radii.chip),
        )
        Spacer(Modifier.width(Space.m))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.labelLarge,
                color = Pal.TextPrimary,
            )
            Text(
                body,
                style = MaterialTheme.typography.bodySmall,
                color = Pal.TextSecondary,
            )
        }
    }
}

@Composable
private fun Controls(
    clayMode: Boolean,
    onClayMode: (Boolean) -> Unit,
    clayIndex: Int,
    onClayIndex: (Int) -> Unit,
    strength: Float,
    onStrength: (Float) -> Unit,
    spin: Float,
    onSpin: (Float) -> Unit,
    pedestal: Boolean,
    onPedestal: (Boolean) -> Unit,
    expanded: Boolean,
    onExpanded: (Boolean) -> Unit,
    onReset: () -> Unit,
    onSaveImage: () -> Unit,
    onExportObj: () -> Unit,
    onExportStl: () -> Unit,
    onNewPhoto: () -> Unit,
) {
    val summary = buildString {
        append(if (clayMode) "Clay" else "Photo")
        if (clayMode) append(" · ${ClayPresets[clayIndex].name}")
        if (pedestal) append(" · Base")
    }

    Surface(
        shape = Radii.panel,
        color = Pal.Panel,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = Space.l, vertical = Space.s)) {
            // Header: tap to show or hide the tools.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = Sizes.touch)
                    .clickable { onExpanded(!expanded) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Tools",
                        style = MaterialTheme.typography.titleMedium,
                        color = Pal.TextPrimary,
                    )
                    Text(
                        summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = Pal.TextMuted,
                    )
                }
                Text(
                    if (expanded) "Hide" else "Show",
                    style = MaterialTheme.typography.labelMedium,
                    color = Pal.Accent,
                )
            }

            if (expanded) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = Space.xs),
                    horizontalArrangement = Arrangement.spacedBy(Space.s),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Choice(label = "Clay", selected = clayMode, onClick = { onClayMode(true) })
                    Choice(label = "Photo", selected = !clayMode, onClick = { onClayMode(false) })
                    Spacer(Modifier.weight(1f))
                    TextButton(
                        onClick = onReset,
                        modifier = Modifier.heightIn(min = Sizes.touch),
                    ) {
                        Text(
                            "Reset view",
                            style = MaterialTheme.typography.labelMedium,
                            color = Pal.TextSecondary,
                        )
                    }
                }

                if (clayMode) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = Space.xs)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ClayPresets.forEachIndexed { index, preset ->
                            Swatch(
                                preset = preset,
                                selected = index == clayIndex,
                                onClick = { onClayIndex(index) },
                            )
                        }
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
                    modifier = Modifier.fillMaxWidth().padding(top = Space.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Choice(label = if (pedestal) "Base on" else "Base off", selected = pedestal, onClick = { onPedestal(!pedestal) })
                    Spacer(Modifier.weight(1f))
                    Text(
                        "Drag to turn · pinch to zoom",
                        style = MaterialTheme.typography.bodySmall,
                        color = Pal.TextMuted,
                    )
                }
            }

            Spacer(Modifier.height(Space.m))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                OutlinedButton(
                    onClick = onExportObj,
                    modifier = Modifier.weight(1f).height(Sizes.touch),
                    shape = Radii.control,
                ) { Text("OBJ", style = MaterialTheme.typography.labelMedium) }
                OutlinedButton(
                    onClick = onExportStl,
                    modifier = Modifier.weight(1f).height(Sizes.touch),
                    shape = Radii.control,
                ) { Text("STL", style = MaterialTheme.typography.labelMedium) }
                Button(
                    onClick = onSaveImage,
                    modifier = Modifier.weight(1f).height(Sizes.touch),
                    shape = Radii.control,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Pal.Accent,
                        contentColor = Pal.AccentInk,
                    ),
                ) { Text("PNG", style = MaterialTheme.typography.labelMedium) }
            }

            TextButton(
                onClick = onNewPhoto,
                modifier = Modifier.fillMaxWidth().heightIn(min = Sizes.touch),
            ) {
                Text(
                    "Use another photo",
                    style = MaterialTheme.typography.labelMedium,
                    color = Pal.TextSecondary,
                )
            }
        }
    }
}

/** A clay colour dot. The touch area is 48 dp even though the dot is smaller. */
@Composable
private fun Swatch(preset: ClayPreset, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(Sizes.touch)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .border(
                    width = if (selected) 2.5.dp else 1.dp,
                    color = if (selected) Pal.Accent else Pal.Stroke,
                    shape = CircleShape,
                )
                .padding(4.dp)
                .background(preset.color, CircleShape),
        )
    }
}

/** Small toggle. The touch area is 48 dp even though the pill looks smaller. */
@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .heightIn(min = Sizes.touch)
            .widthIn(min = 92.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = Radii.chip,
            color = if (selected) Pal.AccentSoft else Pal.SurfaceHigh,
            modifier = Modifier.height(36.dp),
        ) {
            Box(
                modifier = Modifier.padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) Pal.Accent else Pal.TextSecondary,
                )
            }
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
        modifier = Modifier.fillMaxWidth().padding(top = Space.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Pal.TextSecondary)
        Spacer(Modifier.weight(1f))
        Text(output, style = MaterialTheme.typography.labelSmall, color = Pal.Accent)
    }
    Slider(
        value = value,
        onValueChange = onChange,
        valueRange = range,
        modifier = Modifier.heightIn(min = Sizes.touch),
        colors = SliderDefaults.colors(
            thumbColor = Pal.Accent,
            activeTrackColor = Pal.Accent,
            inactiveTrackColor = Pal.Stroke,
        ),
    )
}
