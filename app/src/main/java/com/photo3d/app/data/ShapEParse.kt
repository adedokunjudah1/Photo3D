package com.photo3d.app.data

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OnnxValue
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import com.photo3d.app.mesh.Mesh
import com.photo3d.app.mesh.MeshOps
import java.nio.FloatBuffer

/** Input preparation and ONNX output parsing for [ShapEModel]. */
internal object ShapEParse {
    const val INPUT_SIZE = 256

    /** Center-crop to 256 x 256, normalise to [-1, 1], channel-first (1, 3, 256, 256). */
    fun preprocess(source: Bitmap): FloatArray {
        val side = minOf(source.width, source.height)
        val left = (source.width - side) / 2
        val top = (source.height - side) / 2
        val square = Bitmap.createBitmap(INPUT_SIZE, INPUT_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(square)
        canvas.drawBitmap(source, Rect(left, top, left + side, top + side), Rect(0, 0, INPUT_SIZE, INPUT_SIZE), Paint(Paint.FILTER_BITMAP_FLAG))
        val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
        square.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        if (square !== source) square.recycle()
        val plane = INPUT_SIZE * INPUT_SIZE
        val out = FloatArray(3 * plane)
        for (i in 0 until plane) {
            val p = pixels[i]
            out[i] = (((p shr 16) and 0xFF) / 127.5f) - 1f
            out[plane + i] = (((p shr 8) and 0xFF) / 127.5f) - 1f
            out[2 * plane + i] = ((p and 0xFF) / 127.5f) - 1f
        }
        return out
    }

    fun parseMesh(result: OrtSession.Result): Mesh? {
        val outputs = ArrayList<Pair<String, OnnxValue>>()
        val iter = result.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            outputs.add(entry.key to entry.value)
        }
        var vertices: FloatArray? = null
        var faces: IntArray? = null
        var colors: FloatArray? = null

        // 1. Prefer outputs with clear names.
        for ((name, value) in outputs) {
            val lower = name.lowercase()
            if (value !is OnnxTensor) continue
            val shape = value.info.shape
            if (lower.contains("vert") || lower.contains("vtx") || lower.contains("point")) {
                val data = flattenFloats(value.value)
                if (data != null && data.size >= 9) vertices = data
            } else if (lower.contains("face") || lower.contains("tri") || lower.contains("index")) {
                val data = flattenInts(value.value)
                if (data != null && data.size >= 3) faces = data
            } else if (lower.contains("color") || lower.contains("colour")) {
                val data = flattenFloats(value.value)
                if (data != null && data.size >= 3) colors = data
            }
            if (shape.isEmpty()) continue
        }

        // 2. No names matched: guess from shapes.
        if (vertices == null || faces == null) {
            for ((_, value) in outputs) {
                if (value !is OnnxTensor) continue
                val f = flattenFloats(value.value)
                val i = flattenInts(value.value)
                if (i != null && i.size >= 3 && i.size % 3 == 0 && faces == null && vertices == null) {
                    faces = i
                }
                if (f != null && f.size >= 9 && f.size % 3 == 0) {
                    if (vertices == null) vertices = f
                    else if (faces == null) {
                        // A float index list works as faces when the values are whole numbers.
                        val asInt = IntArray(f.size)
                        var whole = true
                        for (k in f.indices) {
                            val r = kotlin.math.round(f[k])
                            if (kotlin.math.abs(r - f[k]) > 0.01f) { whole = false; break }
                            asInt[k] = r.toInt()
                        }
                        if (whole) faces = asInt
                    }
                }
            }
        }

        val v = vertices ?: return null
        var f = faces ?: return null
        val vertexCount = v.size / 3
        if (vertexCount < 4 || f.isEmpty() || f.size % 3 != 0) return null

        val remap = IntArray(vertexCount) { it }
        val newPositions = FloatArray(vertexCount * 3)
        System.arraycopy(v, 0, newPositions, 0, vertexCount * 3)
        val newColors = FloatArray(vertexCount * 3)
        if (colors != null && colors.size >= vertexCount * 3) {
            for (k in 0 until vertexCount * 3) newColors[k] = colors[k].coerceIn(0f, 1f)
        } else {
            for (k in 0 until vertexCount * 3) newColors[k] = 0.78f
        }
        // Make indices zero-based and keep only valid triangles.
        val minIdx = f.minOrNull() ?: 0
        val maxIdx = f.maxOrNull() ?: 0
        val zeroBased = minIdx >= 1
        val clean = ArrayList<Int>(f.size)
        var t = 0
        while (t + 2 < f.size) {
            val a = if (zeroBased) f[t] - 1 else f[t]
            val b = if (zeroBased) f[t + 1] - 1 else f[t + 1]
            val c = if (zeroBased) f[t + 2] - 1 else f[t + 2]
            if (a in 0 until vertexCount && b in 0 until vertexCount && c in 0 until vertexCount && a != b && b != c && a != c) {
                clean.add(remap[a]); clean.add(remap[b]); clean.add(remap[c])
            }
            t += 3
        }
        if (clean.isEmpty()) return null
        if (maxIdx > vertexCount && minIdx >= 0 && maxIdx < vertexCount + 1) {
            // Mesh was already zero-based.
        }
        val indices = clean.toIntArray()
        val mesh = Mesh(newPositions, FloatArray(newPositions.size), indices, "shap_e_idea", newColors)
        mesh.computeNormals()
        return MeshOps.normalize(mesh)
    }

    private fun flattenFloats(value: Any?): FloatArray? = when (value) {
        null -> null
        is FloatArray -> value
        is FloatBuffer -> {
            val copy = FloatArray(value.remaining())
            value.duplicate().get(copy)
            copy
        }
        is Array<*> -> {
            val list = ArrayList<Float>()
            fun walk(v: Any?) {
                when (v) {
                    is FloatArray -> for (x in v) list.add(x)
                    is Array<*> -> for (x in v) walk(x)
                    is Number -> list.add(v.toFloat())
                    else -> Unit
                }
            }
            walk(value)
            list.toFloatArray()
        }
        else -> null
    }

    private fun flattenInts(value: Any?): IntArray? = when (value) {
        null -> null
        is LongArray -> IntArray(value.size) { value[it].toInt() }
        is IntArray -> value
        is Array<*> -> {
            val list = ArrayList<Int>()
            fun walk(v: Any?) {
                when (v) {
                    is LongArray -> for (x in v) list.add(x.toInt())
                    is IntArray -> for (x in v) list.add(x)
                    is FloatArray -> for (x in v) list.add(x.toInt())
                    is Array<*> -> for (x in v) walk(x)
                    is Number -> list.add(v.toInt())
                    else -> Unit
                }
            }
            walk(value)
            if (list.isEmpty()) null else list.toIntArray()
        }
        is Number -> intArrayOf(value.toInt())
        else -> null
    }

}
