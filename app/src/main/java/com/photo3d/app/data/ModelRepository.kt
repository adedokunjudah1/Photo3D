package com.photo3d.app.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import com.photo3d.app.export.Exporter
import com.photo3d.app.io.ModelLoader
import com.photo3d.app.mesh.Mesh
import com.photo3d.app.mesh.MeshOps
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * Saves models, exports and reference images on the phone.
 *
 * All files go to the app's own external folder:
 *   /Android/data/com.photo3d.app/files/Photo3D/exports/
 * No storage permission is needed and nothing leaves the phone.
 */
object ModelRepository {

    const val KIND_SCAN = "scan"
    const val KIND_IDEA = "idea"

    data class SavedModel(
        val file: File,
        val name: String,
        val kind: String,
        val heightMm: Float,
        val created: Long,
        val triangles: Int,
    )

    fun exportsDir(context: Context): File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        val dir = File(base, "Photo3D/exports")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    /** Obj/STL/GLB for a printed or cast model. The mesh is scaled to heightMm and units are millimetres. */
    fun exportScan(context: Context, mesh: Mesh, heightMm: Float, baseName: String = "scan"): SavedModel {
        val dir = exportsDir(context)
        val stamp = System.currentTimeMillis()
        val clean = baseName.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val name = "${clean}_$stamp"
        val scaled = MeshOps.scaledToHeight(mesh, heightMm)

        // OBJ + MTL
        val objFile = File(dir, "$name.obj")
        FileOutputStream(objFile).use { out ->
            Exporter.writeObj(out, scaled, "clay", floatArrayOf(0.78f, 0.74f, 0.69f))
        }
        File(dir, "photo3d.mtl").writeText(
            Exporter.mtlText("clay", floatArrayOf(0.78f, 0.74f, 0.69f), 0f, 0.8f)
        )

        // STL (millimetres)
        val stlFile = File(dir, "$name.stl")
        FileOutputStream(stlFile).use { out -> Exporter.writeStl(out, scaled) }

        // GLB (single file for sharing and viewing)
        val glbFile = File(dir, "$name.glb")
        FileOutputStream(glbFile).use { out ->
            Exporter.writeGlb(out, scaled, "clay", floatArrayOf(0.78f, 0.74f, 0.69f), 0f, 0.8f)
        }

        writeMeta(context, glbFile, KIND_SCAN, heightMm, scaled.triangleCount, stamp)
        return SavedModel(glbFile, name, KIND_SCAN, heightMm, stamp, scaled.triangleCount)
    }

    /** Save a 1-photo AI idea as GLB. It is a viewing model, not a casting model. */
    fun saveIdea(context: Context, mesh: Mesh, baseName: String = "idea"): SavedModel {
        val dir = exportsDir(context)
        val stamp = System.currentTimeMillis()
        val clean = baseName.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val name = "${clean}_$stamp"
        val normalized = MeshOps.normalize(mesh)
        val glbFile = File(dir, "$name.glb")
        FileOutputStream(glbFile).use { out ->
            Exporter.writeGlb(out, normalized, "clay", floatArrayOf(0.80f, 0.76f, 0.70f), 0f, 0.75f)
        }
        writeMeta(context, glbFile, KIND_IDEA, 0f, normalized.triangleCount, stamp)
        return SavedModel(glbFile, name, KIND_IDEA, 0f, stamp, normalized.triangleCount)
    }

    /** Save a PNG reference image (for the "Send to Sculpt Reference" action). */
    fun saveReference(context: Context, bitmap: Bitmap, baseName: String = "reference"): File {
        val dir = exportsDir(context)
        val file = File(dir, "${baseName}_${System.currentTimeMillis()}.png")
        FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
        return file
    }

    fun list(context: Context): List<SavedModel> {
        val dir = exportsDir(context)
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".glb") } ?: return emptyList()
        return files.map { file ->
            val meta = readMeta(file)
            SavedModel(
                file = file,
                name = meta.optString("name", file.nameWithoutExtension),
                kind = meta.optString("kind", KIND_SCAN),
                heightMm = meta.optDouble("heightMm", 0.0).toFloat(),
                created = meta.optLong("created", file.lastModified()),
                triangles = meta.optInt("triangles", 0),
            )
        }.sortedByDescending { it.created }
    }

    fun loadModel(file: File): Mesh = ModelLoader.load(file.readBytes(), file.name)

    /** Delete a model and all of its export files. */
    fun delete(context: Context, model: SavedModel) {
        val dir = exportsDir(context)
        val base = model.file.nameWithoutExtension
        listOf("$base.glb", "$base.obj", "$base.stl", "$base.json").forEach { name ->
            val f = File(dir, name)
            if (f.exists()) f.delete()
        }
    }

    fun shareIntent(context: Context, file: File): Intent {
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val mime = when (file.extension.lowercase()) {
            "glb" -> "model/gltf-binary"
            "stl" -> "model/stl"
            "obj" -> "text/plain"
            "png" -> "image/png"
            else -> "*/*"
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(intent, "Share ${file.name}")
    }

    /** Model file that sits next to a .glb (same base name, other extension). */
    fun sibling(file: File, ext: String): File = File(file.parentFile, "${file.nameWithoutExtension}.$ext")

    private fun metaFile(glbFile: File): File =
        File(glbFile.parentFile, "${glbFile.nameWithoutExtension}.json")

    private fun writeMeta(
        context: Context, glbFile: File, kind: String, heightMm: Float, triangles: Int, created: Long,
    ) {
        val json = JSONObject()
            .put("name", glbFile.nameWithoutExtension)
            .put("kind", kind)
            .put("heightMm", heightMm.toDouble())
            .put("triangles", triangles)
            .put("created", created)
            .put("units", if (kind == KIND_SCAN) "mm" else "unit")
        metaFile(glbFile).writeText(json.toString(2))
    }

    private fun readMeta(glbFile: File): JSONObject {
        val f = metaFile(glbFile)
        return if (f.exists()) {
            try {
                JSONObject(f.readText())
            } catch (_: Exception) {
                JSONObject()
            }
        } else JSONObject()
    }
}
