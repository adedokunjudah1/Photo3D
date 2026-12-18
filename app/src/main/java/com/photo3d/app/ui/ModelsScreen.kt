package com.photo3d.app.ui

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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.photo3d.app.data.ModelRepository
import com.photo3d.app.ui.theme.Pal
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** "My Models": all saved .glb/.obj/.stl models in a grid. */
@Composable
fun ModelsScreen(onBack: () -> Unit, onOpen: (ModelRepository.SavedModel) -> Unit) {
    val context = LocalContext.current
    var models by remember { mutableStateOf(ModelRepository.list(context)) }

    Column(modifier = Modifier.fillMaxSize().background(Pal.Navy).padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("Back", color = Pal.White) }
            Text("My Models (${models.size})", color = Pal.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        }
        Text(
            "Folder: ${ModelRepository.exportsDir(context).absolutePath}",
            color = Pal.TextMuted,
            fontSize = 10.sp,
        )
        Spacer(Modifier.height(10.dp))
        if (models.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("No models yet", color = Pal.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text("Scan a sculpture or create an AI idea. Saved models appear here.", color = Pal.TextSecondary, fontSize = 13.sp, textAlign = TextAlign.Center)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.fillMaxWidth().weight(1f),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(models, key = { it.file.absolutePath }) { model ->
                    ModelCard(
                        model = model,
                        onOpen = { onOpen(model) },
                        onDelete = {
                            ModelRepository.delete(context, model)
                            models = ModelRepository.list(context)
                        },
                    )
                }
                item { Spacer(Modifier.height(84.dp)) }
            }
        }
    }
}

@Composable
private fun ModelCard(model: ModelRepository.SavedModel, onOpen: () -> Unit, onDelete: () -> Unit) {
    val isIdea = model.kind == ModelRepository.KIND_IDEA
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Pal.NavyCard)
            .border(1.dp, Pal.Stroke, RoundedCornerShape(16.dp))
            .clickable(onClick = onOpen)
            .padding(12.dp),
    ) {
        Text(
            if (isIdea) "AI IDEA" else "SCAN",
            color = if (isIdea) Pal.Warn else Pal.Gold,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(4.dp))
        Text(model.name, color = Pal.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
        Spacer(Modifier.height(4.dp))
        if (model.heightMm > 0f) {
            Text(
                String.format(Locale.US, "Height %.1f cm", model.heightMm / 10f),
                color = Pal.TextSecondary,
                fontSize = 11.sp,
            )
        }
        if (model.triangles > 0) {
            Text("${model.triangles} triangles", color = Pal.TextSecondary, fontSize = 11.sp)
        }
        val date = SimpleDateFormat("dd MMM HH:mm", Locale.US).format(Date(model.created))
        Text(date, color = Pal.TextMuted, fontSize = 10.sp)
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(Pal.Gold)
                    .clickable(onClick = onOpen)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text("Open", color = Pal.GoldInk, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0x33FF5A5A))
                    .clickable(onClick = onDelete)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text("Delete", color = Pal.Bad, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
