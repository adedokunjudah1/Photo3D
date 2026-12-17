package com.photo3d.app.data

import android.content.Context
import java.io.File

/**
 * Small on-device settings store (SharedPreferences). No network, no sync.
 */
class AppSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("photo3d_settings", Context.MODE_PRIVATE)

    /** Fast, Balanced or High. Controls feature count and photo size during a scan. */
    var photoQuality: String
        get() = prefs.getString("quality", "Balanced") ?: "Balanced"
        set(value) = prefs.edit().putString("quality", value).apply()

    var autoCapture: Boolean
        get() = prefs.getBoolean("auto_capture", true)
        set(value) = prefs.edit().putBoolean("auto_capture", value).apply()

    /** Default export format: OBJ, STL or GLB. All three are always written. */
    var exportFormat: String
        get() = prefs.getString("export_format", "OBJ") ?: "OBJ"
        set(value) = prefs.edit().putString("export_format", value).apply()

    companion object {
        fun maxSideFor(quality: String): Int = when (quality) {
            "Fast" -> 640
            "High" -> 1100
            else -> 860
        }

        fun featuresFor(quality: String): Int = when (quality) {
            "Fast" -> 900
            "High" -> 2800
            else -> 1800
        }

        /** Delete temporary scan photos and cached files. Keeps exported models. */
        fun clearCache(context: Context) {
            val root = context.cacheDir
            root.listFiles()?.forEach { it.deleteRecursively() }
            val scans = File(context.filesDir, "scans")
            scans.listFiles()?.forEach { it.deleteRecursively() }
        }
    }
}
