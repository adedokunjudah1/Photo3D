package com.photo3d.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.Image
import com.photo3d.app.export.Blueprint
import com.photo3d.app.export.Exporter
import com.photo3d.app.image.ImageLoader
import com.photo3d.app.io.ModelLoader
import com.photo3d.app.mesh.Mesh
import com.photo3d.app.mesh.MeshOps
import com.photo3d.app.net.GeneratorClient
import com.photo3d.app.render.GlViewer
import com.photo3d.app.render.Materials
import com.photo3d.app.sculpt.SculptTool
import com.photo3d.app.ui.theme.Pal
import com.photo3d.app.ui.theme.Photo3DTypography
import com.photo3d.app.ui.theme.Radii
import com.photo3d.app.ui.theme.Sizes
import com.photo3d.app.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val VIEWS = listOf("front" to "Front", "back" to "Back", "left" to "Left", "right" to "Right")
internal val TABS = listOf("Sculpt", "Material", "Casting", "Export")

@Composable
fun Photo3DScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("photo3d", Context.MODE_PRIVATE) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    var previews by remember { mutableStateOf<Map<String, Bitmap>>(emptyMap()) }
    var pendingView by remember { mutableStateOf("front") }
    var serverUrl by remember { mutableStateOf(prefs.getString("server_url", "") ?: "") }
    var engine by remember { mutableStateOf(prefs.getString("engine", "hunyuan3d") ?: "hunyuan3d") }

    var mesh by remember { mutableStateOf<Mesh?>(null) }
    var meshLabel by remember { mutableStateOf("") }
    var prePlinth by remember { mutableStateOf<Mesh?>(null) }
    var plinthOn by remember { mutableStateOf(false) }
    var hollowOn by remember { mutableStateOf(false) }
    var heightText by remember { mutableStateOf("150") }
    var unit by remember { mutableStateOf("mm") }

    var matIndex by remember { mutableIntStateOf(0) }
    var tool by remember { mutableStateOf(SculptTool.ORBIT) }
    var brushRadius by remember { mutableFloatStateOf(46f) }
    var brushStrength by remember { mutableFloatStateOf(0.6f) }
    var invertBrush by remember { mutableStateOf(false) }
    var turntable by remember { mutableStateOf(true) }

    var panelExpanded by remember { mutableStateOf(true) }
    var tab by remember { mutableIntStateOf(0) }
    var viewer by remember { mutableStateOf<GlViewer?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var bpSheet by remember { mutableStateOf<Bitmap?>(null) }

    val heightMm = (heightText.toFloatOrNull() ?: 0f).let { if (unit == "cm") it * 10f else it }.takeIf { it > 1f } ?: 150f

    fun say(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    fun loadMesh(newMesh: Mesh, label: String) {
        prePlinth = null
        plinthOn = false
        hollowOn = false
        tool = SculptTool.ORBIT
        mesh = newMesh
        meshLabel = label
        viewer?.setMesh(newMesh)
        panelExpanded = true
        tab = 0
    }

    LaunchedEffect(matIndex) { viewer?.setMaterial(Materials[matIndex]) }
    LaunchedEffect(tool, brushRadius, brushStrength, invertBrush) {
        viewer?.setTool(tool, brushRadius, brushStrength, invertBrush)
    }
    LaunchedEffect(turntable, tool) {
        viewer?.setTurntable(if (turntable && tool == SculptTool.ORBIT) 0.55f else 0f)
    }

    // ------------------------------------------------------------ pick a photo
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                busy = "Reading photo…"
                try {
                    val bmp = withContext(Dispatchers.IO) { ImageLoader.load(context, uri, 1400) }
                    previews = previews + (pendingView to bmp)
                } catch (t: Throwable) {
                    failure = t.message ?: "Could not read the photo."
                } finally {
                    busy = null
                }
            }
        }
    }

    // ------------------------------------------------------------ open a model file
    val openModel = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                busy = "Opening the model…"
                try {
                    val (loaded, name) = withContext(Dispatchers.IO) {
                        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                            ?: error("Could not read the file.")
                        val name = (uri.lastPathSegment ?: "model").substringAfterLast('/').substringAfterLast(':')
                        ModelLoader.load(bytes, name) to name
                    }
                    loadMesh(loaded, name)
                } catch (t: Throwable) {
                    failure = t.message ?: t.javaClass.simpleName
                } finally {
                    busy = null
                }
            }
        }
    }

    // ------------------------------------------------------------ generation
    fun runGenerate() {
        val front = previews["front"]
        if (front == null) {
            say("Add the front photo first.")
            return
        }
        if (serverUrl.isBlank()) {
            say("Set the server address first. See the README.")
            return
        }
        prefs.edit().putString("server_url", serverUrl.trim()).putString("engine", engine).apply()
        scope.launch {
            busy = "Starting the generator…"
            try {
                val ordered = VIEWS.mapNotNull { (key, _) -> previews[key]?.let { key to it } }
                val glb = withContext(Dispatchers.IO) {
                    val payload = ordered.map { (key, bmp) -> key to jpegBytes(bmp) }
                    GeneratorClient.generate(serverUrl, engine, payload) { step ->
                        mainHandler.post { busy = step }
                    }.glb
                }
                busy = "Opening the model…"
                val loaded = withContext(Dispatchers.Default) { ModelLoader.load(glb, "model.glb") }
                loadMesh(loaded, if (engine == "trellis2") "TRELLIS.2" else "Hunyuan3D 2.1")
                say("Model ready. Sculpt it, or export it.")
            } catch (t: Throwable) {
                failure = t.message ?: t.javaClass.simpleName
            } finally {
                busy = null
            }
        }
    }

    // ------------------------------------------------------------ exports
    fun stamp(): String = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())

    fun castCopy(scaleToMm: Boolean): Mesh {
        val current = mesh ?: error("No model.")
        var m = current.copy()
        if (hollowOn) m = MeshOps.hollow(m, 0.03f)
        return MeshOps.scaledToHeight(m, if (scaleToMm) heightMm else heightMm / 1000f)
    }

    val saveStl = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("model/stl")) { uri: Uri? ->
        if (uri != null && mesh != null) {
            val mm = heightMm
            val hollow = hollowOn
            val source = mesh!!.copy()
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        var m = source
                        if (hollow) m = MeshOps.hollow(m, 0.03f)
                        val outMesh = MeshOps.scaledToHeight(m, mm)
                        context.contentResolver.openOutputStream(uri)?.use { Exporter.writeStl(it, outMesh) }
                            ?: error("Could not write the file.")
                    }
                    say("Saved watertight STL in millimetres (${mm.toInt()} mm tall)")
                } catch (t: Throwable) {
                    say(t.message ?: "Export failed.")
                }
            }
        }
    }

    val saveObj = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
        if (uri != null && mesh != null) {
            val mm = heightMm
            val hollow = hollowOn
            val mat = Materials[matIndex]
            val source = mesh!!.copy()
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        var m = source
                        if (hollow) m = MeshOps.hollow(m, 0.03f)
                        val outMesh = MeshOps.scaledToHeight(m, mm)
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            Exporter.writeObjWithMtl(out, outMesh, mat.name.lowercase(Locale.US), mat.base, mat.metallic, mat.roughness)
                        } ?: error("Could not write the file.")
                    }
                    say("Saved OBJ + MTL (ZIP) in millimetres")
                } catch (t: Throwable) {
                    say(t.message ?: "Export failed.")
                }
            }
        }
    }

    val saveGlb = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("model/gltf-binary")) { uri: Uri? ->
        if (uri != null && mesh != null) {
            val mm = heightMm
            val hollow = hollowOn
            val mat = Materials[matIndex]
            val source = mesh!!.copy()
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        var m = source
                        if (hollow) m = MeshOps.hollow(m, 0.03f)
                        val outMesh = MeshOps.scaledToHeight(m, mm / 1000f)
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            Exporter.writeGlb(out, outMesh, mat.name.lowercase(Locale.US), mat.base, mat.metallic, mat.roughness)
                        } ?: error("Could not write the file.")
                    }
                    say("Saved GLB in metres")
                } catch (t: Throwable) {
                    say(t.message ?: "Export failed.")
                }
            }
        }
    }

    val saveBlueprint = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri: Uri? ->
        val sheet = bpSheet
        if (uri != null && sheet != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            sheet.compress(Bitmap.CompressFormat.PNG, 100, out)
                        } ?: error("Could not write the file.")
                    }
                    say("Saved carve reference sheet (front, side, top)")
                } catch (t: Throwable) {
                    say(t.message ?: "Export failed.")
                }
            }
        }
    }

    fun runBlueprint() {
        val v = viewer ?: return
        val m = mesh ?: return
        val mm = heightMm
        val b = m.bounds()
        val h = b[4] - b[1]
        val size = if (h > 1e-6f) {
            val f = mm / h
            Blueprint.sizeLine(mm, (b[3] - b[0]) * f, (b[5] - b[2]) * f)
        } else "—"
        val title = meshLabel.ifBlank { "Model" }
        v.captureOrtho(0) { front ->
            mainHandler.post {
                v.captureOrtho(1) { side ->
                    mainHandler.post {
                        v.captureOrtho(2) { top ->
                            mainHandler.post {
                                val sheet = Blueprint.compose(front, side, top, title, size)
                                bpSheet = sheet
                                saveBlueprint.launch("photo3d-blueprint-${stamp()}.png")
                            }
                        }
                    }
                }
            }
        }
    }

    fun togglePlinth(on: Boolean) {
        val current = mesh ?: return
        if (on) {
            val base = prePlinth ?: current
            prePlinth = base
            val withBase = MeshOps.addPlinth(base)
            mesh = withBase
            viewer?.setPreviewMesh(withBase)
        } else {
            val base = prePlinth
            if (base != null) {
                mesh = base
                viewer?.setPreviewMesh(base)
            }
        }
        plinthOn = on
    }

    fun makeWatertight() {
        val current = mesh ?: return
        val withPlinth = plinthOn
        val base = prePlinth ?: current
        scope.launch {
            busy = "Making the mesh watertight…"
            try {
                val (fixed, reportText) = withContext(Dispatchers.Default) {
                    val pair = MeshOps.makeWatertight(base)
                    if (withPlinth) pair.first to (pair.second + "\nPlinth is a closed solid.") else pair
                }
                if (withPlinth) {
                    prePlinth = fixed
                    val rebuilt = withContext(Dispatchers.Default) { MeshOps.addPlinth(fixed) }
                    mesh = rebuilt
                    viewer?.setPreviewMesh(rebuilt)
                } else {
                    prePlinth = null
                    mesh = fixed
                    viewer?.setPreviewMesh(fixed)
                }
                failure = null
                say(reportText.lineSequence().first())
            } catch (t: Throwable) {
                say(t.message ?: "Could not close the mesh.")
            } finally {
                busy = null
            }
        }
    }

    // ------------------------------------------------------------ screen
    Box(Modifier.fillMaxSize().background(Pal.Bg)) {
        AndroidView(
            factory = { ctx ->
                GlViewer(ctx).also { gl ->
                    viewer = gl
                    gl.setMaterial(Materials[matIndex])
                    gl.setTool(tool, brushRadius, brushStrength, invertBrush)
                    gl.setTurntable(if (turntable) 0.55f else 0f)
                    mesh?.let { gl.setMesh(it) }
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
                    Text("Photo3D", style = MaterialTheme.typography.titleLarge, color = Pal.TextPrimary)
                    val subtitle = mesh?.let {
                        val name = meshLabel.ifBlank { "Model" }
                        "$name · ${String.format(Locale.US, "%,d", it.triangleCount)} triangles"
                    } ?: "Photo to 3D sculpture · SculptForge tools"
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Pal.TextSecondary)
                }
            }

            if (mesh == null) {
                Spacer(Modifier.height(Space.s))
                HomeContent(
                    modifier = Modifier.weight(1f),
                    previews = previews,
                    serverUrl = serverUrl,
                    onServerUrl = { serverUrl = it },
                    engine = engine,
                    onEngine = { engine = it; prefs.edit().putString("engine", it).apply() },
                    busy = busy,
                    onPick = { view -> pendingView = view; pickPhoto.launch("image/*") },
                    onRemove = { view -> previews = previews - view },
                    onGenerate = { runGenerate() },
                    onOpen = { openModel.launch(arrayOf("*/*")) },
                    onSample = {
                        scope.launch {
                            busy = "Building the offline sample…"
                            try {
                                val s = withContext(Dispatchers.Default) { ModelLoader.sample() }
                                loadMesh(s, "Offline sample")
                            } catch (t: Throwable) {
                                failure = t.message ?: "Could not build the sample."
                            } finally {
                                busy = null
                            }
                        }
                    },
                )
            } else {
                Spacer(Modifier.weight(1f))
                if (panelExpanded) {
                    Spacer(Modifier.height(Space.s))
                }
                ToolsPanel(
                    expanded = panelExpanded,
                    onExpanded = { panelExpanded = it },
                    tab = tab,
                    onTab = { tab = it },
                    tool = tool,
                    onTool = { tool = it },
                    brushRadius = brushRadius,
                    onBrushRadius = { brushRadius = it },
                    brushStrength = brushStrength,
                    onBrushStrength = { brushStrength = it },
                    invert = invertBrush,
                    onInvert = { invertBrush = it },
                    turntable = turntable,
                    onTurntable = { turntable = it },
                    matIndex = matIndex,
                    onMatIndex = { matIndex = it },
                    plinthOn = plinthOn,
                    onPlinth = { togglePlinth(it) },
                    hollowOn = hollowOn,
                    onHollow = { hollowOn = it },
                    heightText = heightText,
                    onHeightText = { heightText = it },
                    unit = unit,
                    onUnit = { unit = it },
                    sizeLine = MeshOps.sizeText(mesh!!, heightMm, unit),
                    onWatertight = { makeWatertight() },
                    onUndo = { viewer?.undo() },
                    onResetSculpt = { viewer?.resetSculpt() },
                    onStl = { saveStl.launch("photo3d-${stamp()}.stl") },
                    onObj = { saveObj.launch("photo3d-${stamp()}-obj.zip") },
                    onGlb = { saveGlb.launch("photo3d-${stamp()}.glb") },
                    onBlueprint = { runBlueprint() },
                    onNew = {
                        mesh = null
                        prePlinth = null
                        plinthOn = false
                        hollowOn = false
                        meshLabel = ""
                        viewer?.clearMesh()
                    },
                )
                Spacer(Modifier.height(Space.m))
            }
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
                }
            }
        }

        failure?.let { text ->
            AlertDialog(
                onDismissRequest = { failure = null },
                containerColor = Pal.Panel,
                title = {
                    Text("Message", style = MaterialTheme.typography.titleMedium, color = Pal.TextPrimary)
                },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(text, style = MaterialTheme.typography.bodySmall, color = Pal.TextPrimary)
                    }
                },
                confirmButton = {
                    TextButton(onClick = { failure = null }, modifier = Modifier.heightIn(min = Sizes.touch)) { Text("Close") }
                },
            )
        }
    }
}

// ============================================================ home

@Composable
private fun HomeContent(
    modifier: Modifier,
    previews: Map<String, Bitmap>,
    serverUrl: String,
    onServerUrl: (String) -> Unit,
    engine: String,
    onEngine: (String) -> Unit,
    busy: String?,
    onPick: (String) -> Unit,
    onRemove: (String) -> Unit,
    onGenerate: () -> Unit,
    onOpen: () -> Unit,
    onSample: () -> Unit,
) {
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        Text(
            "Turn one photo into a solid 3D model.",
            style = Photo3DTypography.displaySmall,
            color = Pal.TextPrimary,
        )
        Spacer(Modifier.height(Space.xs))
        Text(
            "Generate with Hunyuan3D 2.1 or TRELLIS.2 on your server. Then sculpt, preview, and export for casting. Viewing and tools work offline.",
            style = MaterialTheme.typography.bodySmall,
            color = Pal.TextSecondary,
        )
        Spacer(Modifier.height(Space.m))

        // 1. Photos: front is required, the other three help the back.
        Panel {
            Text("1. Photos", style = MaterialTheme.typography.titleMedium, color = Pal.TextPrimary)
            Text(
                "Front is needed. Back, left and right give a better back shape.",
                style = MaterialTheme.typography.bodySmall,
                color = Pal.TextSecondary,
            )
            Spacer(Modifier.height(Space.s))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                for ((key, label) in VIEWS) {
                    val bmp = previews[key]
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Pal.SurfaceHigh)
                                .border(
                                    width = if (key == "front") 2.dp else 1.dp,
                                    color = if (bmp != null) Pal.Accent else Pal.Stroke,
                                    shape = RoundedCornerShape(12.dp),
                                )
                                .clickable { onPick(key) },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = label,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Text("+", style = MaterialTheme.typography.titleLarge, color = Pal.TextMuted)
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            label + if (key == "front") "*" else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (key == "front") Pal.Accent else Pal.TextSecondary,
                        )
                        if (bmp != null) {
                            Text(
                                "Remove",
                                style = MaterialTheme.typography.labelSmall,
                                color = Pal.TextMuted,
                                modifier = Modifier.clickable { onRemove(key) }.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(Space.s))

        // 2. Server and engine.
        Panel {
            Text("2. Generator", style = MaterialTheme.typography.titleMedium, color = Pal.TextPrimary)
            Spacer(Modifier.height(Space.s))
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                ChipButton("Hunyuan3D 2.1", engine == "hunyuan3d") { onEngine("hunyuan3d") }
                ChipButton("TRELLIS.2", engine == "trellis2") { onEngine("trellis2") }
            }
            Spacer(Modifier.height(Space.s))
            OutlinedTextField(
                value = serverUrl,
                onValueChange = onServerUrl,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Server address") },
                placeholder = { Text("http://192.168.1.20:8000") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            Spacer(Modifier.height(Space.xs))
            Text(
                "The server runs Hunyuan3D 2.1 or TRELLIS.2 and keeps the API key. See server/README.md.",
                style = MaterialTheme.typography.bodySmall,
                color = Pal.TextMuted,
            )
            Spacer(Modifier.height(Space.m))
            Button(
                onClick = onGenerate,
                enabled = busy == null,
                shape = Radii.button,
                colors = ButtonDefaults.buttonColors(containerColor = Pal.Accent, contentColor = Pal.AccentInk),
                modifier = Modifier.fillMaxWidth().height(Sizes.button),
            ) {
                Text("Generate 3D model", style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(Space.xs))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                OutlinedButton(
                    onClick = onOpen,
                    shape = Radii.control,
                    modifier = Modifier.weight(1f).height(Sizes.touch),
                ) { Text("Open GLB/OBJ/STL", style = MaterialTheme.typography.labelMedium) }
                OutlinedButton(
                    onClick = onSample,
                    shape = Radii.control,
                    modifier = Modifier.weight(1f).height(Sizes.touch),
                ) { Text("Offline sample", style = MaterialTheme.typography.labelMedium) }
            }
        }

        Spacer(Modifier.height(Space.s))

        Panel {
            Text("Workflow", style = MaterialTheme.typography.titleMedium, color = Pal.TextPrimary)
            Spacer(Modifier.height(Space.xs))
            FlowStep("1", "Generate", "Hunyuan3D 2.1 or TRELLIS.2 on your server makes a real closed model, not a depth plane.")
            FlowStep("2", "Clean in SculptForge", "Smooth, Push/Pull, Carve, Flatten, Pinch and Inflate. Undo any stroke.")
            FlowStep("3", "Carve reference", "Export front, side and top blueprints with a grid as one PNG.")
            FlowStep("4", "Casting", "Add a plinth, make it watertight, hollow it, set size in mm or cm, export STL for the printer or a mould.")
        }
        Spacer(Modifier.height(Space.xl))
    }
}

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = Radii.panel, color = Pal.Panel, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Space.l), content = content)
    }
}

@Composable
private fun FlowStep(number: String, title: String, body: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
        Box(
            modifier = Modifier.size(24.dp).background(Pal.AccentSoft, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Text(number, style = MaterialTheme.typography.labelMedium, color = Pal.Accent) }
        Spacer(Modifier.width(Space.s))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = Pal.TextPrimary)
            Text(body, style = MaterialTheme.typography.bodySmall, color = Pal.TextSecondary)
        }
    }
}
