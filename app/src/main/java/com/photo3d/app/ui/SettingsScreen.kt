package com.photo3d.app.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.photo3d.app.data.AppSettings
import com.photo3d.app.data.ShapEModel
import com.photo3d.app.ui.theme.Pal

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { AppSettings(context) }
    var quality by remember { mutableStateOf(settings.photoQuality) }
    var autoCapture by remember { mutableStateOf(settings.autoCapture) }
    var exportFormat by remember { mutableStateOf(settings.exportFormat) }
    val aiRamOk = remember { ShapEModel.hasEnoughRam(context) }
    val aiModelOk = remember { ShapEModel.hasModel(context) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Pal.Navy)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("Back", color = Pal.White) }
            Text("Settings", color = Pal.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))

        Section("Photo quality (scan)")
        OptionRow(
            options = listOf("Fast", "Balanced", "High"),
            selected = quality,
            onSelect = { value ->
                quality = value
                settings.photoQuality = value
            },
        )
        Text(
            "Fast = smaller photos, quicker. High = more detail for small carvings, more RAM and time.",
            color = Pal.TextMuted,
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
        )

        Section("Auto-capture")
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Auto-capture ON (every 9°)", color = Pal.White, fontSize = 15.sp)
            Switch(
                checked = autoCapture,
                onCheckedChange = { value ->
                    autoCapture = value
                    settings.autoCapture = value
                },
                colors = SwitchDefaults.colors(checkedThumbColor = Pal.GoldInk, checkedTrackColor = Pal.Gold),
            )
        }
        Spacer(Modifier.height(12.dp))

        Section("Export format default")
        OptionRow(
            options = listOf("OBJ", "STL", "GLB"),
            selected = exportFormat,
            onSelect = { value ->
                exportFormat = value
                settings.exportFormat = value
            },
        )
        Text(
            "Scans always save OBJ, STL and GLB together, so any printer, CNC or mould shop can use the file.",
            color = Pal.TextMuted,
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
        )

        Section("Storage")
        Text(
            "Models are saved on this phone only: /Photo3D/exports/ (app external files). No internet permission.",
            color = Pal.TextSecondary,
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = {
                AppSettings.clearCache(context)
                Toast.makeText(context, "Cache cleared. Saved models are kept.", Toast.LENGTH_SHORT).show()
            },
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Pal.NavyHigh, contentColor = Pal.White),
        ) { Text("Clear cache") }
        Spacer(Modifier.height(18.dp))

        Section("1-photo AI (Shap-E INT8)")
        Text(
            "RAM check (needs 4 GB or more): " + (if (aiRamOk) "OK" else "not enough - AI is off") +
                "\nModel file (assets/models/shap_e_int8.onnx): " + (if (aiModelOk) "found" else "missing - demo idea is shown"),
            color = Pal.TextSecondary,
            fontSize = 13.sp,
            lineHeight = 19.sp,
        )
        Spacer(Modifier.height(18.dp))

        Section("Offline")
        Text(
            "Airplane mode: ON is fine. Scan, viewer, sculpt tools, exports and Shap-E all run on this phone.",
            color = Pal.TextSecondary,
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun Section(title: String) {
    Text(title, color = Pal.Gold, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 6.dp))
}

@Composable
private fun OptionRow(options: List<String>, selected: String, onSelect: (String) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (option in options) {
            val isSelected = option == selected
            Text(
                option,
                color = if (isSelected) Pal.GoldInk else Pal.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isSelected) Pal.Gold else Color(0x1AFFFFFF))
                    .border(1.dp, if (isSelected) Pal.Gold else Pal.Stroke, RoundedCornerShape(12.dp))
                    .clickable { onSelect(option) }
                    .padding(vertical = 12.dp)
                    .let { it },
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}
