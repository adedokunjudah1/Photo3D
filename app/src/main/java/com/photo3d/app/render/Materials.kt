package com.photo3d.app.render

import androidx.compose.ui.graphics.Color

/**
 * Preview materials. The values go to the GPU shader; uiColor is the swatch in the UI.
 */
class MaterialPreset(
    val name: String,
    val base: FloatArray,
    val roughness: Float,
    val metallic: Float,
    val noise: Float,
    val uiColor: Color,
)

val Materials = listOf(
    MaterialPreset(
        name = "Clay",
        base = floatArrayOf(0.78f, 0.47f, 0.33f),
        roughness = 0.78f,
        metallic = 0.0f,
        noise = 0.0f,
        uiColor = Color(0xFFC87A57),
    ),
    MaterialPreset(
        name = "Ivory",
        base = floatArrayOf(0.91f, 0.87f, 0.78f),
        roughness = 0.42f,
        metallic = 0.0f,
        noise = 0.0f,
        uiColor = Color(0xFFEDE6D6),
    ),
    MaterialPreset(
        name = "Stone",
        base = floatArrayOf(0.52f, 0.53f, 0.52f),
        roughness = 0.92f,
        metallic = 0.0f,
        noise = 1.0f,
        uiColor = Color(0xFF8A8F92),
    ),
    MaterialPreset(
        name = "Bronze",
        base = floatArrayOf(0.72f, 0.46f, 0.20f),
        roughness = 0.32f,
        metallic = 0.9f,
        noise = 0.0f,
        uiColor = Color(0xFFB07C3A),
    ),
)
