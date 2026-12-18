package com.photo3d.app.ui

import android.net.Uri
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.photo3d.app.data.ModelRepository
import com.photo3d.app.data.ShapEModel
import com.photo3d.app.image.ImageLoader
import com.photo3d.app.ui.theme.Pal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
/**
 * 1-photo AI idea: Shap-E INT8 on ONNX Runtime. Idea only, never for casting.
 * Shows a warning and falls back to a demo mesh when the model is missing.
 */
@Composable
fun IdeaProcessingScreen(
    uri: Uri,
    onBack: () -> Unit,
    onOpen: (ModelRepository.SavedModel, String) -> Unit,
) {
    val context = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var status by remember { mutableStateOf("Loading photo...") }
    var result by remember { mutableStateOf<ShapEModel.IdeaResult?>(null) }
    var saved by remember { mutableStateOf<ModelRepository.SavedModel?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(uri) {
        val outcome = withContext(Dispatchers.Default) {
            try {
                val bitmap = ImageLoader.load(context, uri, 1024)
                val generated = ShapEModel.generate(context, bitmap) { s ->
                    mainHandler.post { status = s }
                }
                val model = ModelRepository.saveIdea(context, generated.mesh)
                Result.success(generated to model)
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }
        outcome.onSuccess { (generated, model) ->
            result = generated
            saved = model
        }.onFailure {
            error = "Could not read the photo: ${it.message ?: it.javaClass.simpleName}"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Pal.Navy)
            .padding(horizontal = 20.dp, vertical = 12.dp),
    ) {
        TextButton(onClick = onBack) { Text("Back", color = Pal.White) }
        when {
            error != null -> {
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(error ?: "", color = Pal.Bad, fontSize = 17.sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(18.dp))
                    Button(onClick = onBack) { Text("Choose another photo") }
                }
            }

            result == null || saved == null -> {
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("AI Idea (Shap-E INT8)", color = Pal.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    Text("AI Guess - Not accurate for casting - Use as idea, fix by hand", color = Pal.Warn, fontSize = 14.sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(26.dp))
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(6.dp)),
                        color = Pal.Gold,
                        trackColor = Pal.NavyCard,
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(status, color = Pal.TextSecondary, fontSize = 14.sp, textAlign = TextAlign.Center)
                }
            }

            else -> {
                val r = result!!
                val model = saved!!
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("Idea ready", color = Pal.Gold, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(12.dp))
                    InfoCard("AI Guess - Not accurate for casting - Use as idea, fix by hand")
                    Spacer(Modifier.height(10.dp))
                    if (r.dummy) {
                        InfoCard(r.message)
                    } else {
                        InfoCard("Generated with Shap-E INT8 on this phone.\nTriangles: ${r.mesh.triangleCount}")
                    }
                    Spacer(Modifier.height(24.dp))
                    Button(
                        onClick = { onOpen(model, r.message) },
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Pal.Gold, contentColor = Pal.GoldInk),
                    ) { Text("Open in Viewer", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onBack,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) { Text("Back to Home", color = Pal.White) }
                }
            }
        }
    }
}

@Composable
internal fun InfoCard(text: String) {
    Text(
        text = text,
        color = Pal.White,
        fontSize = 14.sp,
        lineHeight = 21.sp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Pal.NavyCard)
            .padding(14.dp),
    )
}
