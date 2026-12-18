package com.photo3d.app.data

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import com.photo3d.app.mesh.Mesh
import com.photo3d.app.mesh.MeshOps
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 1-photo idea generator: Shap-E quantized to INT8, run with ONNX Runtime Mobile.
 *
 * This is for IDEAS only. It is never used for casting.
 * The model file is assets/models/shap_e_int8.onnx (under 100 MB).
 * If the file is missing or the phone has less than 4 GB of RAM, the app still
 * works: it returns a small demo mesh and says so on screen.
 */
object ShapEModel {

    const val ASSET_PATH = "models/shap_e_int8.onnx"

    data class IdeaResult(val mesh: Mesh, val dummy: Boolean, val message: String)

    /** True when the app has enough memory to run the INT8 model (4 GB or more). */
    fun hasEnoughRam(context: Context): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return true
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return !am.isLowRamDevice && info.totalMem >= 4L * 1024L * 1024L * 1024L
    }

    /** True when the ONNX file is really inside the APK assets. */
    fun hasModel(context: Context): Boolean = try {
        context.assets.open(ASSET_PATH).use { input ->
            val buf = ByteArray(16)
            input.read(buf) >= 8
        }
    } catch (_: Exception) {
        false
    }

    /**
     * Run the model on a background thread. Never throws: on any problem it
     * returns the built-in demo idea mesh with dummy = true.
     */
    fun generate(context: Context, bitmap: Bitmap, progress: (String) -> Unit): IdeaResult {
        if (!hasModel(context)) {
            return IdeaResult(
                mesh = demoMesh(),
                dummy = true,
                message = "Shap-E model file is missing (assets/models/shap_e_int8.onnx). Showing a demo idea.",
            )
        }
        return try {
            progress("Loading Shap-E INT8 model...")
            val result = runOnnx(context, bitmap, progress)
            if (result == null) {
                IdeaResult(
                    mesh = demoMesh(),
                    dummy = true,
                    message = "Shap-E model has an unexpected output shape. Showing a demo idea.",
                )
            } else {
                val cleaned = clean(result)
                IdeaResult(mesh = cleaned, dummy = false, message = "AI Guess - Not accurate for casting - Use as idea, fix by hand")
            }
        } catch (t: Throwable) {
            IdeaResult(
                mesh = demoMesh(),
                dummy = true,
                message = "AI model error: ${t.message ?: t.javaClass.simpleName}. Showing a demo idea.",
            )
        }
    }

    // ------------------------------------------------------------ ONNX

    private fun runOnnx(context: Context, bitmap: Bitmap, progress: (String) -> Unit): Mesh? {
        progress("Preparing 256 x 256 input...")
        val input = ShapEParse.preprocess(bitmap)
        val bytes = context.assets.open(ASSET_PATH).use { it.readBytes() }
        val env = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions()
        var session: OrtSession? = null
        try {
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            options.setIntraOpNumThreads(4)
            try {
                options.addNnapi()
            } catch (_: Throwable) {
                // NNAPI is optional; the CPU path with 4 threads always works.
            }
            progress("Running Shap-E on this phone...")
            session = try {
                env.createSession(bytes, options)
            } catch (_: Throwable) {
                // Some devices fail with NNAPI. Retry on the CPU.
                options.setIntraOpNumThreads(4)
                env.createSession(bytes, options)
            }
            val inputName = session.inputNames.firstOrNull() ?: return null
            val shape = longArrayOf(1, 3, ShapEParse.INPUT_SIZE.toLong(), ShapEParse.INPUT_SIZE.toLong())
            OnnxTensor.createTensor(env, FloatBuffer.wrap(input), shape).use { tensor ->
                session.run(mapOf(inputName to tensor)).use { result ->
                    progress("Reading mesh from model output...")
                    return ShapEParse.parseMesh(result)
                }
            }
        } finally {
            try {
                session?.close()
            } catch (_: Throwable) {
            }
            try {
                options.close()
            } catch (_: Throwable) {
            }
        }
    }

    // ------------------------------------------------------------ clean-up

    /** Quality rules for Shap-E output: drop unused vertices and smooth once. */
    private fun clean(mesh: Mesh): Mesh {
        val used = BooleanArray(mesh.vertexCount)
        for (i in mesh.indices) if (i in used.indices) used[i] = true
        val remap = IntArray(mesh.vertexCount) { -1 }
        var next = 0
        for (i in used.indices) if (used[i]) remap[i] = next++
        if (next == 0) return mesh
        val positions = FloatArray(next * 3)
        val colors = FloatArray(next * 3)
        val srcColors = mesh.colors
        for (old in used.indices) {
            val n = remap[old]
            if (n < 0) continue
            positions[n * 3] = mesh.positions[old * 3]
            positions[n * 3 + 1] = mesh.positions[old * 3 + 1]
            positions[n * 3 + 2] = mesh.positions[old * 3 + 2]
            if (srcColors != null && srcColors.size >= old * 3 + 3) {
                colors[n * 3] = srcColors[old * 3]
                colors[n * 3 + 1] = srcColors[old * 3 + 1]
                colors[n * 3 + 2] = srcColors[old * 3 + 2]
            } else {
                colors[n * 3] = 0.78f; colors[n * 3 + 1] = 0.78f; colors[n * 3 + 2] = 0.78f
            }
        }
        val indices = IntArray(mesh.indices.size) { remap[mesh.indices[it]].coerceAtLeast(0) }

        // Laplacian smoothing, one iteration, to take off spikes.
        val neighbors = Array(next) { HashSet<Int>() }
        var t = 0
        while (t + 2 < indices.size) {
            val a = indices[t]; val b = indices[t + 1]; val c = indices[t + 2]
            neighbors[a].add(b); neighbors[a].add(c)
            neighbors[b].add(a); neighbors[b].add(c)
            neighbors[c].add(a); neighbors[c].add(b)
            t += 3
        }
        val smoothed = positions.copyOf()
        for (i in 0 until next) {
            val nb = neighbors[i]
            if (nb.isEmpty()) continue
            var sx = 0f; var sy = 0f; var sz = 0f
            for (j in nb) {
                sx += positions[j * 3]; sy += positions[j * 3 + 1]; sz += positions[j * 3 + 2]
            }
            val inv = 1f / nb.size
            smoothed[i * 3] = positions[i * 3] * 0.5f + sx * inv * 0.5f
            smoothed[i * 3 + 1] = positions[i * 3 + 1] * 0.5f + sy * inv * 0.5f
            smoothed[i * 3 + 2] = positions[i * 3 + 2] * 0.5f + sz * inv * 0.5f
        }
        val out = Mesh(smoothed, FloatArray(smoothed.size), indices, mesh.name, colors)
        out.computeNormals()
        return MeshOps.normalize(out)
    }

    // ------------------------------------------------------------ demo fallback

    /** Low-poly demo idea mesh, used when the model file is absent. */
    fun demoMesh(): Mesh {
        val points = ArrayList<FloatArray>()
        val colors = ArrayList<FloatArray>()
        val rows = 26
        val cols = 40
        for (r in 1 until rows) {
            val phi = PI.toFloat() * r / rows
            for (c in 0 until cols) {
                val theta = 2f * PI.toFloat() * c / cols
                val bump = 1f + 0.22f * sin(phi * 3f) * cos(theta * 2f) + 0.10f * sin(theta * 5f + phi * 4f)
                val x = sin(phi) * cos(theta) * bump
                val y = cos(phi) * 0.9f * bump
                val z = sin(phi) * sin(theta) * bump
                points.add(floatArrayOf(x, y, z))
                colors.add(
                    floatArrayOf(
                        0.55f + 0.25f * sin(phi * 2f),
                        0.50f + 0.20f * cos(theta * 2f),
                        0.42f + 0.18f * sin(theta + phi),
                    )
                )
            }
        }
        val p = FloatArray(points.size * 3)
        val c = FloatArray(points.size * 3)
        for ((i, pt) in points.withIndex()) {
            p[i * 3] = pt[0]; p[i * 3 + 1] = pt[1]; p[i * 3 + 2] = pt[2]
            c[i * 3] = colors[i][0]; c[i * 3 + 1] = colors[i][1]; c[i * 3 + 2] = colors[i][2]
        }
        return RadialMesher.build(p, c, "idea_demo")
    }
}
