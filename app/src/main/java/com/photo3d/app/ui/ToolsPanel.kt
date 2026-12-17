package com.photo3d.app.ui

import androidx.compose.foundation.background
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.photo3d.app.render.Materials
import com.photo3d.app.sculpt.SculptTool
import com.photo3d.app.ui.theme.Pal
import com.photo3d.app.ui.theme.Radii
import com.photo3d.app.ui.theme.Sizes
import com.photo3d.app.ui.theme.Space
import java.util.Locale
// ============================================================ tools panel

@Composable
internal fun ToolsPanel(
    expanded: Boolean,
    onExpanded: (Boolean) -> Unit,
    tab: Int,
    onTab: (Int) -> Unit,
    tool: SculptTool,
    onTool: (SculptTool) -> Unit,
    brushRadius: Float,
    onBrushRadius: (Float) -> Unit,
    brushStrength: Float,
    onBrushStrength: (Float) -> Unit,
    invert: Boolean,
    onInvert: (Boolean) -> Unit,
    turntable: Boolean,
    onTurntable: (Boolean) -> Unit,
    matIndex: Int,
    onMatIndex: (Int) -> Unit,
    plinthOn: Boolean,
    onPlinth: (Boolean) -> Unit,
    hollowOn: Boolean,
    onHollow: (Boolean) -> Unit,
    heightText: String,
    onHeightText: (String) -> Unit,
    unit: String,
    onUnit: (String) -> Unit,
    sizeLine: String,
    onWatertight: () -> Unit,
    onUndo: () -> Unit,
    onResetSculpt: () -> Unit,
    onStl: () -> Unit,
    onObj: () -> Unit,
    onGlb: () -> Unit,
    onBlueprint: () -> Unit,
    onNew: () -> Unit,
) {
    val summary = when (tab) {
        0 -> if (tool == SculptTool.ORBIT) "Orbit" else tool.label
        1 -> Materials[matIndex].name
        2 -> buildString {
            if (plinthOn) append("Plinth · ")
            if (hollowOn) append("Hollow · ")
            append(sizeLine)
        }
        else -> "STL · OBJ · GLB · Blueprint"
    }

    Surface(shape = Radii.panel, color = Pal.Panel, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = Space.l, vertical = Space.s)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = Sizes.touch)
                    .clickable { onExpanded(!expanded) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Tools", style = MaterialTheme.typography.titleMedium, color = Pal.TextPrimary)
                    Text(summary, style = MaterialTheme.typography.bodySmall, color = Pal.TextMuted)
                }
                Text(
                    if (expanded) "Hide" else "Show",
                    style = MaterialTheme.typography.labelMedium,
                    color = Pal.Accent,
                )
            }

            if (expanded) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(Space.s),
                ) {
                    for (i in TABS.indices) ChipButton(TABS[i], tab == i) { onTab(i) }
                }
                Spacer(Modifier.height(Space.s))

                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState()),
                ) {
                    when (tab) {
                        0 -> {
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(Space.xs),
                            ) {
                                for (t in SculptTool.values()) {
                                    ChipButton(t.label, tool == t) { onTool(t) }
                                }
                            }
                            Spacer(Modifier.height(Space.xs))
                            if (tool == SculptTool.ORBIT) {
                                Text(
                                    "Drag to turn 360° left/right and 360° up/down. Pinch to zoom. Pick a tool to sculpt.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Pal.TextSecondary,
                                )
                            } else {
                                Text(
                                    "Drag one finger over the model to sculpt. Pinch with two fingers to zoom. The turntable pauses while a sculpt tool is on.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Pal.TextSecondary,
                                )
                            }
                            SliderRow("Brush size", brushRadius, 14f..110f, "${brushRadius.toInt()} dp") { onBrushRadius(it) }
                            SliderRow("Strength", brushStrength, 0.1f..1.4f, String.format(Locale.US, "%.2f", brushStrength)) { onBrushStrength(it) }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(Space.s),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ChipButton("Invert", invert) { onInvert(!invert) }
                                ChipButton(if (turntable) "Turntable on" else "Turntable off", turntable) { onTurntable(!turntable) }
                                Spacer(Modifier.weight(1f))
                                SmallTextButton("Undo") { onUndo() }
                                SmallTextButton("Reset") { onResetSculpt() }
                            }
                        }

                        1 -> {
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(Space.s),
                            ) {
                                for (i in Materials.indices) {
                                    val m = Materials[i]
                                    Row(
                                        modifier = Modifier
                                            .clip(Radii.chip)
                                            .background(if (matIndex == i) Pal.AccentSoft else Pal.SurfaceHigh)
                                            .clickable { onMatIndex(i) }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(Modifier.size(18.dp).background(m.uiColor, CircleShape))
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            m.name,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (matIndex == i) Pal.Accent else Pal.TextSecondary,
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(Space.s))
                            Text(
                                when (Materials[matIndex].name) {
                                    "Bronze" -> "Bronze preview: metal look with a sharp highlight. Good for planning a cast."
                                    "Stone" -> "Stone preview: matte with fine grain. Good for carving from stone."
                                    "Ivory" -> "Ivory preview: soft, smooth finish."
                                    else -> "Clay preview: matte warm terracotta look."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = Pal.TextSecondary,
                            )
                        }

                        2 -> {
                            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                                ChipButton(if (plinthOn) "Base / Plinth on" else "Base / Plinth off", plinthOn) { onPlinth(!plinthOn) }
                                ChipButton(if (hollowOn) "Hollow on" else "Hollow off", hollowOn) { onHollow(!hollowOn) }
                            }
                            Spacer(Modifier.height(Space.s))
                            OutlinedButton(
                                onClick = onWatertight,
                                shape = Radii.control,
                                modifier = Modifier.fillMaxWidth().height(Sizes.touch),
                            ) { Text("Make Watertight", style = MaterialTheme.typography.labelMedium) }
                            Spacer(Modifier.height(Space.s))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = heightText,
                                    onValueChange = { onHeightText(it.filter { c -> c.isDigit() || c == '.' }) },
                                    modifier = Modifier.width(130.dp),
                                    singleLine = true,
                                    label = { Text("Height") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                )
                                Spacer(Modifier.width(Space.s))
                                ChipButton("mm", unit == "mm") { onUnit("mm") }
                                Spacer(Modifier.width(Space.xs))
                                ChipButton("cm", unit == "cm") { onUnit("cm") }
                            }
                            Spacer(Modifier.height(Space.xs))
                            Text("Model size: $sizeLine", style = MaterialTheme.typography.bodySmall, color = Pal.TextPrimary)
                            Text(
                                if (hollowOn) "Hollow: 3% wall (about ${String.format(Locale.US, "%.1f", heightMmOf(heightText, unit) * 0.03f)} mm). Applied on export. STL is in millimetres."
                                else "Scale and hollow apply on export. STL is in millimetres.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Pal.TextMuted,
                            )
                        }

                        else -> {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                                Button(
                                    onClick = onStl,
                                    shape = Radii.control,
                                    colors = ButtonDefaults.buttonColors(containerColor = Pal.Accent, contentColor = Pal.AccentInk),
                                    modifier = Modifier.weight(1f).height(Sizes.touch),
                                ) { Text("STL", style = MaterialTheme.typography.labelMedium) }
                                OutlinedButton(
                                    onClick = onObj,
                                    shape = Radii.control,
                                    modifier = Modifier.weight(1f).height(Sizes.touch),
                                ) { Text("OBJ", style = MaterialTheme.typography.labelMedium) }
                                OutlinedButton(
                                    onClick = onGlb,
                                    shape = Radii.control,
                                    modifier = Modifier.weight(1f).height(Sizes.touch),
                                ) { Text("GLB", style = MaterialTheme.typography.labelMedium) }
                            }
                            Spacer(Modifier.height(Space.s))
                            OutlinedButton(
                                onClick = onBlueprint,
                                shape = Radii.control,
                                modifier = Modifier.fillMaxWidth().height(Sizes.touch),
                            ) { Text("Blueprint PNG (front, side, top)", style = MaterialTheme.typography.labelMedium) }
                            Spacer(Modifier.height(Space.xs))
                            Text(
                                "STL for 3D printing, CNC or a mould. OBJ for Blender and SculptForge. GLB for other 3D apps. Blueprint for carving from wood or clay.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Pal.TextSecondary,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(Space.xs))
            }

            SmallTextButton("New model / Open another") { onNew() }
        }
    }
}

private fun heightMmOf(text: String, unit: String): Float {
    val v = text.toFloatOrNull() ?: 0f
    return (if (unit == "cm") v * 10f else v).takeIf { it > 1f } ?: 150f
}

@Composable
internal fun ChipButton(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .heightIn(min = 40.dp)
            .clip(Radii.chip)
            .background(if (selected) Pal.AccentSoft else Pal.SurfaceHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) Pal.Accent else Pal.TextSecondary,
        )
    }
}

@Composable
private fun SmallTextButton(label: String, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        color = Pal.Accent,
        modifier = Modifier
            .clip(Radii.control)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
    )
}

@Composable
private fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, output: String, onChange: (Float) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = Space.s),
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
        modifier = Modifier.heightIn(min = 36.dp),
        colors = SliderDefaults.colors(
            thumbColor = Pal.Accent,
            activeTrackColor = Pal.Accent,
            inactiveTrackColor = Pal.Stroke,
        ),
    )
}

internal fun jpegBytes(bitmap: android.graphics.Bitmap): ByteArray {
    val maxSide = 1024
    val longest = maxOf(bitmap.width, bitmap.height)
    val scaled = if (longest > maxSide) {
        val s = maxSide.toFloat() / longest
        android.graphics.Bitmap.createScaledBitmap(bitmap, maxOf(1, (bitmap.width * s).toInt()), maxOf(1, (bitmap.height * s).toInt()), true)
    } else bitmap
    val out = java.io.ByteArrayOutputStream()
    scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out)
    if (scaled !== bitmap) scaled.recycle()
    return out.toByteArray()
}
