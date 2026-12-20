package com.photo3d.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.photo3d.app.ui.theme.Pal

/**
 * Home: two big buttons. Scan is the primary path (accurate for casting).
 * Upload Photos is secondary: pick 1 to 40 photos from the device.
 */
@Composable
fun HomeScreen(
    aiAvailable: Boolean,
    onScan: () -> Unit,
    onUploadPhotos: () -> Unit,
    onDemoScan: () -> Unit,
    onIdea: () -> Unit,
    onModels: () -> Unit,
    onSettings: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Pal.Navy)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 28.dp),
    ) {
        Text("Photo3D", color = Pal.White, fontSize = 34.sp, fontWeight = FontWeight.Bold)
        Text(
            "100% on-device. Works in airplane mode.",
            color = Pal.TextSecondary,
            fontSize = 14.sp,
        )
        Text(
            "No server. No account. No internet after install.",
            color = Pal.TextMuted,
            fontSize = 12.sp,
        )
        Spacer(Modifier.height(28.dp))

        // Primary: Scan real sculpture.
        Button(
            onClick = onScan,
            modifier = Modifier
                .fillMaxWidth()
                .height(104.dp),
            shape = RoundedCornerShape(22.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Pal.Gold, contentColor = Pal.GoldInk),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("SCAN REAL SCULPTURE", fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                Text("40 photos - Accurate for Casting", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }
        Spacer(Modifier.height(16.dp))

        // Secondary: upload photos from the phone (1 to 40) and build a model.
        OutlinedButton(
            onClick = onUploadPhotos,
            modifier = Modifier
                .fillMaxWidth()
                .height(92.dp),
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(2.dp, Pal.White),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Pal.White),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("UPLOAD PHOTOS", fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                Text(
                    "Pick 1 to 40 photos from your device",
                    fontSize = 13.sp,
                    color = Pal.TextSecondary,
                    textAlign = TextAlign.Center,
                )
            }
        }
        Spacer(Modifier.height(20.dp))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(
                onClick = onModels,
                modifier = Modifier.weight(1f).height(52.dp),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, Pal.Stroke),
            ) { Text("My Models", color = Pal.White, fontWeight = FontWeight.SemiBold) }
            OutlinedButton(
                onClick = onSettings,
                modifier = Modifier.weight(1f).height(52.dp),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, Pal.Stroke),
            ) { Text("Settings", color = Pal.White, fontWeight = FontWeight.SemiBold) }
        }
        Spacer(Modifier.height(12.dp))

        // 1-photo AI idea stays available as a small option.
        OutlinedButton(
            onClick = onIdea,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, if (aiAvailable) Pal.White else Pal.Stroke),
        ) {
            Text(
                if (aiAvailable) "AI Idea from 1 photo (not for casting)" else "AI Idea from 1 photo - needs 4 GB RAM",
                color = Pal.TextSecondary,
                fontSize = 13.sp,
            )
        }
        Spacer(Modifier.height(14.dp))

        // Test helper: real multi-view renders, no camera or sculpture needed.
        OutlinedButton(
            onClick = onDemoScan,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, Pal.Stroke),
        ) {
            Text("Demo: 40 test photos (no sculpture needed)", color = Pal.TextSecondary, fontSize = 13.sp)
        }
        Spacer(Modifier.height(22.dp))

        Text(
            "Scan: 40 photos around the sculpture -> point cloud -> closed mesh -> real size -> OBJ / STL / GLB.",
            color = Pal.TextMuted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
        Spacer(Modifier.height(18.dp))
    }
}
