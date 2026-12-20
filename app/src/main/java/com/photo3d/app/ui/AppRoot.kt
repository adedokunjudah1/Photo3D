package com.photo3d.app.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.photo3d.app.data.ShapEModel
import com.photo3d.app.ui.theme.Pal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface Screen {
    data object Home : Screen
    data class Scan(val demo: Boolean = false) : Screen
    data class ScanProcess(val photos: List<String>) : Screen
    data class IdeaProcess(val uri: String) : Screen
    data class Viewer(val path: String, val notice: String? = null) : Screen
    data object Models : Screen
    data object Settings : Screen
}

@Composable
fun AppRoot() {
    val context = LocalContext.current
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    val aiAvailable = remember { ShapEModel.hasEnoughRam(context) }
    val scope = rememberCoroutineScope()
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) screen = Screen.IdeaProcess(uri.toString())
    }
    // Upload photos: pick 1 to 40 images from the phone and run the Scan pipeline.
    val pickPhotos = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNullOrEmpty()) return@rememberLauncherForActivityResult
        if (uris.size > 40) {
            Toast.makeText(context, "Using the first 40 photos", Toast.LENGTH_SHORT).show()
        }
        scope.launch {
            val paths = withContext(Dispatchers.IO) {
                val dir = File(context.filesDir, "scans/upload_${System.currentTimeMillis()}").apply { mkdirs() }
                val out = ArrayList<String>()
                for ((i, uri) in uris.take(40).withIndex()) {
                    val file = File(dir, "photo_%02d.jpg".format(i + 1))
                    try {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            file.outputStream().use { output -> input.copyTo(output) }
                        }
                    } catch (_: Throwable) {
                    }
                    if (file.exists() && file.length() > 0) out.add(file.absolutePath) else file.delete()
                }
                out
            }
            if (paths.isNotEmpty()) {
                screen = Screen.ScanProcess(paths)
            } else {
                Toast.makeText(context, "Could not read the selected photos", Toast.LENGTH_LONG).show()
            }
        }
    }

    BackHandler(enabled = screen !is Screen.Home) {
        screen = Screen.Home
    }

    Surface(modifier = Modifier.fillMaxSize().background(Pal.Navy), color = Pal.Navy) {
        when (val s = screen) {
            Screen.Home -> HomeScreen(
                aiAvailable = aiAvailable,
                onScan = { screen = Screen.Scan() },
                onUploadPhotos = { pickPhotos.launch("image/*") },
                onDemoScan = { screen = Screen.Scan(demo = true) },
                onIdea = {
                    if (aiAvailable) {
                        pickImage.launch("image/*")
                    } else {
                        Toast.makeText(context, "Your phone is better for Scan, not AI", Toast.LENGTH_LONG).show()
                    }
                },
                onModels = { screen = Screen.Models },
                onSettings = { screen = Screen.Settings },
            )

            is Screen.Scan -> ScanScreen(
                startWithDemo = s.demo,
                onBack = { screen = Screen.Home },
                onFinish = { paths -> screen = Screen.ScanProcess(paths) },
            )

            is Screen.ScanProcess -> ProcessingScreen(
                photos = s.photos,
                onBack = { screen = Screen.Home },
                onOpen = { model -> screen = Screen.Viewer(model.file.absolutePath) },
            )

            is Screen.IdeaProcess -> IdeaProcessingScreen(
                uri = Uri.parse(s.uri),
                onBack = { screen = Screen.Home },
                onOpen = { model, notice -> screen = Screen.Viewer(model.file.absolutePath, notice) },
            )

            is Screen.Viewer -> ViewerScreen(
                path = s.path,
                notice = s.notice,
                onBack = { screen = Screen.Home },
            )

            Screen.Models -> ModelsScreen(
                onBack = { screen = Screen.Home },
                onOpen = { model -> screen = Screen.Viewer(model.file.absolutePath) },
            )

            Screen.Settings -> SettingsScreen(onBack = { screen = Screen.Home })
        }
    }
}
