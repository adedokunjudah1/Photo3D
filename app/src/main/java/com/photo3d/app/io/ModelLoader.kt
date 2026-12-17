package com.photo3d.app.io

import com.photo3d.app.mesh.Mesh
import com.photo3d.app.mesh.MeshOps
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Reads GLB (glTF 2.0 binary), OBJ and STL files into one Mesh, and builds a small
 * built-in sample so the sculpt tools work offline on a fresh install.
 */
object ModelLoader {

    fun load(bytes: ByteArray, fileName: String): Mesh {
        val lower = fileName.lowercase()
        val raw = when {
            bytes.size >= 4 && bytes[0] == 'g'.code.toByte() && bytes[1] == 'l'.code.toByte() -> loadGlb(bytes)
            lower.endsWith(".glb") -> loadGlb(bytes)
            lower.endsWith(".obj") -> loadObj(String(bytes, Charsets.UTF_8))
            lower.endsWith(".stl") -> loadStl(bytes)
            lower.endsWith(".ply") -> throw IllegalStateException("PLY is not supported. Use GLB, OBJ or STL.")
            else -> {
                // Guess from the content.
                val text = String(bytes, 0, minOf(bytes.size, 512), Charsets.UTF_8)
                when {
                    text.startsWith("solid") && text.contains("facet") -> loadStl(bytes)
                    text.contains("\nv ") || text.startsWith("v ") -> loadObj(String(bytes, Charsets.UTF_8))
                    else -> loadGlb(bytes)
                }
            }
        }
        return MeshOps.normalize(raw)
    }

    // ---------------------------------------------------------------- GLB

    fun loadGlb(bytes: ByteArray): Mesh {
        if (bytes.size < 20) throw IllegalStateException("This GLB file is empty or too short.")
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buf.int
        if (magic != 0x46546C67) throw IllegalStateException("Not a GLB file (bad header).")
        buf.int // version
        buf.int // total length
        var json: JSONObject? = null
        var bin = ByteArray(0)
        while (buf.remaining() >= 8) {
            val len = buf.int
            val type = buf.int
            if (len < 0 || len > buf.remaining()) break
            val data = ByteArray(len)
            buf.get(data)
            if (type == 0x4E4F534A) {
                json = JSONObject(String(data, Charsets.UTF_8).trim())
            } else if (type == 0x004E4942) {
                bin = data
            }
        }
        val root = json ?: throw IllegalStateException("This GLB file has no JSON chunk.")
        if (root.has("extensionsRequired")) {
            val ext = root.getJSONArray("extensionsRequired").toString()
            if (ext.contains("draco", true) || ext.contains("meshopt", true)) {
                throw IllegalStateException(
                    "This GLB uses a compressed mesh ($ext), which the phone cannot open. " +
                        "Ask the server for an uncompressed GLB (set decimation/compression off).",
                )
            }
        }
        val meshes = root.optJSONArray("meshes") ?: throw IllegalStateException("This GLB file has no mesh.")
        val reader = GlbReader(root, bin)

        val positions = ArrayList<Float>()
        val normals = ArrayList<Float>()
        val indices = ArrayList<Int>()
        val loaded = BooleanArray(meshes.length())

        fun addMesh(meshIndex: Int, matrix: FloatArray?) {
            if (meshIndex < 0 || meshIndex >= meshes.length()) return
            loaded[meshIndex] = true
            val mesh = meshes.getJSONObject(meshIndex)
            val prims = mesh.optJSONArray("primitives") ?: return
            for (p in 0 until prims.length()) {
                val prim = prims.getJSONObject(p)
                val mode = prim.optInt("mode", 4)
                if (mode != 4) continue // triangles only
                val attrs = prim.optJSONObject("attributes") ?: continue
                val posIdx = attrs.optInt("POSITION", -1)
                if (posIdx < 0) continue
                val pos = reader.floats(posIdx)
                val count = pos.size / 3
                if (count == 0) continue
                val nrm = if (attrs.has("NORMAL")) reader.floats(attrs.optInt("NORMAL")) else FloatArray(0)
                val base = positions.size / 3
                for (i in 0 until count) {
                    var x = pos[i * 3]
                    var y = pos[i * 3 + 1]
                    var z = pos[i * 3 + 2]
                    var nx = if (nrm.size >= (i + 1) * 3) nrm[i * 3] else 0f
                    var ny = if (nrm.size >= (i + 1) * 3) nrm[i * 3 + 1] else 1f
                    var nz = if (nrm.size >= (i + 1) * 3) nrm[i * 3 + 2] else 0f
                    if (matrix != null) {
                        val tx = matrix[0] * x + matrix[4] * y + matrix[8] * z + matrix[12]
                        val ty = matrix[1] * x + matrix[5] * y + matrix[9] * z + matrix[13]
                        val tz = matrix[2] * x + matrix[6] * y + matrix[10] * z + matrix[14]
                        x = tx; y = ty; z = tz
                        val rnx = matrix[0] * nx + matrix[4] * ny + matrix[8] * nz
                        val rny = matrix[1] * nx + matrix[5] * ny + matrix[9] * nz
                        val rnz = matrix[2] * nx + matrix[6] * ny + matrix[10] * nz
                        val l = sqrt(rnx * rnx + rny * rny + rnz * rnz)
                        if (l > 1e-9f) { nx = rnx / l; ny = rny / l; nz = rnz / l }
                    }
                    positions.add(x); positions.add(y); positions.add(z)
                    normals.add(nx); normals.add(ny); normals.add(nz)
                }
                if (prim.has("indices")) {
                    val idx = reader.uints(prim.optInt("indices"))
                    for (k in idx) {
                        if (k >= 0 && k < count) indices.add(base + k)
                    }
                } else {
                    for (k in 0 until count) indices.add(base + k)
                }
            }
        }

        // Walk the scene nodes and apply their transforms.
        val nodes = root.optJSONArray("nodes")
        val scenes = root.optJSONArray("scenes")
        var anyNode = false
        if (nodes != null && scenes != null && scenes.length() > 0) {
            val sceneIndex = root.optInt("scene", 0)
            val scene = scenes.optJSONObject(sceneIndex) ?: scenes.optJSONObject(0)
            val roots = scene?.optJSONArray("nodes")
            if (roots != null) {
                for (i in 0 until roots.length()) {
                    walkNode(nodes, roots.optInt(i), identity(), { addMesh(it, currentMatrix) }, { anyNode = true }, 0)
                }
            }
        } else if (nodes != null) {
            for (i in 0 until nodes.length()) {
                if (nodes.getJSONObject(i).has("mesh")) {
                    addMesh(nodes.getJSONObject(i).optInt("mesh"), nodeMatrix(nodes.getJSONObject(i)))
                    anyNode = true
                }
            }
        }
        if (!anyNode) {
            for (m in 0 until meshes.length()) addMesh(m, null)
        } else {
            for (m in 0 until meshes.length()) if (!loaded[m]) addMesh(m, null)
        }
        if (positions.isEmpty() || indices.isEmpty()) {
            throw IllegalStateException("This GLB file has no triangle mesh.")
        }
        val result = Mesh(positions.toFloatArray(), FloatArray(positions.size), indices.toIntArray(), "AI model")
        result.computeNormals()
        return MeshOps.weld(result)
    }

    private var currentMatrix: FloatArray? = null

    private fun walkNode(
        nodes: JSONArray,
        index: Int,
        parent: FloatArray,
        onMesh: (Int) -> Unit,
        markNode: () -> Unit,
        depth: Int,
    ) {
        if (index < 0 || index >= nodes.length() || depth > 32) return
        val node = nodes.optJSONObject(index) ?: return
        markNode()
        val world = mul(parent, nodeMatrix(node))
        if (node.has("mesh")) {
            currentMatrix = world
            onMesh(node.optInt("mesh"))
            currentMatrix = null
        }
        val children = node.optJSONArray("children")
        if (children != null) {
            for (i in 0 until children.length()) {
                walkNode(nodes, children.optInt(i), world, onMesh, markNode, depth + 1)
            }
        }
    }

    private fun nodeMatrix(node: JSONObject): FloatArray {
        if (node.has("matrix")) {
            val a = node.getJSONArray("matrix")
            val m = FloatArray(16)
            for (i in 0 until minOf(16, a.length())) m[i] = a.getDouble(i).toFloat()
            return m
        }
        val t = node.optJSONArray("translation")
        val r = node.optJSONArray("rotation")
        val s = node.optJSONArray("scale")
        val m = identity()
        m[12] = t?.optDouble(0, 0.0)?.toFloat() ?: 0f
        m[13] = t?.optDouble(1, 0.0)?.toFloat() ?: 0f
        m[14] = t?.optDouble(2, 0.0)?.toFloat() ?: 0f
        val qx = r?.optDouble(0, 0.0)?.toFloat() ?: 0f
        val qy = r?.optDouble(1, 0.0)?.toFloat() ?: 0f
        val qz = r?.optDouble(2, 0.0)?.toFloat() ?: 0f
        val qw = r?.optDouble(3, 1.0)?.toFloat() ?: 1f
        val sx = s?.optDouble(0, 1.0)?.toFloat() ?: 1f
        val sy = s?.optDouble(1, 1.0)?.toFloat() ?: 1f
        val sz = s?.optDouble(2, 1.0)?.toFloat() ?: 1f
        // Rotation matrix from quaternion.
        val r00 = 1 - 2 * (qy * qy + qz * qz)
        val r01 = 2 * (qx * qy - qz * qw)
        val r02 = 2 * (qx * qz + qy * qw)
        val r10 = 2 * (qx * qy + qz * qw)
        val r11 = 1 - 2 * (qx * qx + qz * qz)
        val r12 = 2 * (qy * qz - qx * qw)
        val r20 = 2 * (qx * qz - qy * qw)
        val r21 = 2 * (qy * qz + qx * qw)
        val r22 = 1 - 2 * (qx * qx + qy * qy)
        // Column-major R * S.
        m[0] = r00 * sx; m[1] = r10 * sx; m[2] = r20 * sx
        m[4] = r01 * sy; m[5] = r11 * sy; m[6] = r21 * sy
        m[8] = r02 * sz; m[9] = r12 * sz; m[10] = r22 * sz
        return m
    }

    private fun identity(): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )

    private fun mul(a: FloatArray, b: FloatArray): FloatArray {
        val r = FloatArray(16)
        for (col in 0..3) for (row in 0..3) {
            var sum = 0f
            for (k in 0..3) sum += a[k * 4 + row] * b[col * 4 + k]
            r[col * 4 + row] = sum
        }
        return r
    }

    private class GlbReader(private val root: JSONObject, private val bin: ByteArray) {
        private val views = root.optJSONArray("bufferViews")
        private val accessors = root.optJSONArray("accessors")

        private fun accessor(i: Int): JSONObject =
            accessors?.getJSONObject(i) ?: throw IllegalStateException("GLB accessor $i is missing.")

        private fun view(i: Int): JSONObject =
            views?.getJSONObject(i) ?: throw IllegalStateException("GLB bufferView $i is missing.")

        private fun comps(type: String): Int = when (type) {
            "SCALAR" -> 1
            "VEC2" -> 2
            "VEC3" -> 3
            "VEC4" -> 4
            "MAT4" -> 16
            else -> 1
        }

        private fun compSize(componentType: Int): Int = when (componentType) {
            5120, 5121 -> 1
            5122, 5123 -> 2
            5125, 5126 -> 4
            else -> 4
        }

        private fun readAt(offset: Int, componentType: Int): Float {
            return when (componentType) {
                5120 -> bin[offset].toFloat()
                5121 -> (bin[offset].toInt() and 0xFF).toFloat()
                5122 -> ((bin[offset].toInt() and 0xFF) or (bin[offset + 1].toInt() shl 8)).toShort().toFloat()
                5123 -> ((bin[offset].toInt() and 0xFF) or ((bin[offset + 1].toInt() and 0xFF) shl 8)).toFloat()
                5125 -> ((bin[offset].toLong() and 0xFF) or
                    ((bin[offset + 1].toLong() and 0xFF) shl 8) or
                    ((bin[offset + 2].toLong() and 0xFF) shl 16) or
                    ((bin[offset + 3].toLong() and 0xFF) shl 24)).toFloat()
                else -> ByteBuffer.wrap(bin, offset, 4).order(ByteOrder.LITTLE_ENDIAN).float
            }
        }

        private fun readInt(offset: Int, componentType: Int): Int {
            return when (componentType) {
                5121 -> bin[offset].toInt() and 0xFF
                5123 -> (bin[offset].toInt() and 0xFF) or ((bin[offset + 1].toInt() and 0xFF) shl 8)
                5125 -> (bin[offset].toInt() and 0xFF) or
                    ((bin[offset + 1].toInt() and 0xFF) shl 8) or
                    ((bin[offset + 2].toInt() and 0xFF) shl 16) or
                    ((bin[offset + 3].toInt() and 0xFF) shl 24)
                else -> readAt(offset, 5126).toInt()
            }
        }

        fun floats(index: Int): FloatArray {
            val acc = accessor(index)
            val count = acc.optInt("count", 0)
            val componentType = acc.optInt("componentType", 5126)
            val n = comps(acc.optString("type", "SCALAR"))
            val out = FloatArray(count * n)
            if (!acc.has("bufferView")) return out
            val v = view(acc.optInt("bufferView"))
            val viewOffset = v.optInt("byteOffset", 0)
            val accOffset = acc.optInt("byteOffset", 0)
            val stride = v.optInt("byteStride", 0).let { if (it <= 0) n * compSize(componentType) else it }
            val size = compSize(componentType)
            for (e in 0 until count) {
                val base = viewOffset + accOffset + e * stride
                for (c in 0 until n) {
                    val off = base + c * size
                    if (off + size <= bin.size) out[e * n + c] = readAt(off, componentType)
                }
            }
            return out
        }

        fun uints(index: Int): IntArray {
            val acc = accessor(index)
            val count = acc.optInt("count", 0)
            val componentType = acc.optInt("componentType", 5123)
            val out = IntArray(count)
            if (!acc.has("bufferView")) return out
            val v = view(acc.optInt("bufferView"))
            val viewOffset = v.optInt("byteOffset", 0)
            val accOffset = acc.optInt("byteOffset", 0)
            val size = compSize(componentType)
            val stride = v.optInt("byteStride", 0).let { if (it <= 0) size else it }
            for (e in 0 until count) {
                val off = viewOffset + accOffset + e * stride
                if (off + size <= bin.size) out[e] = readInt(off, componentType)
            }
            return out
        }
    }

    // ---------------------------------------------------------------- OBJ

    fun loadObj(text: String): Mesh {
        val pos = ArrayList<Float>()
        val nrm = ArrayList<Float>()
        val idx = ArrayList<Int>()
        var hasNormals = false
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val parts = line.split(Regex("\\s+"))
            when (parts[0]) {
                "v" -> if (parts.size >= 4) {
                    pos.add(parts[1].toFloatOrNull() ?: 0f)
                    pos.add(parts[2].toFloatOrNull() ?: 0f)
                    pos.add(parts[3].toFloatOrNull() ?: 0f)
                }
                "vn" -> if (parts.size >= 4) {
                    nrm.add(parts[1].toFloatOrNull() ?: 0f)
                    nrm.add(parts[2].toFloatOrNull() ?: 1f)
                    nrm.add(parts[3].toFloatOrNull() ?: 0f)
                    hasNormals = true
                }
                "f" -> if (parts.size >= 4) {
                    val face = IntArray(parts.size - 1)
                    for (i in 1 until parts.size) {
                        val token = parts[i].substringBefore("/")
                        var vi = token.toIntOrNull() ?: 0
                        if (vi < 0) vi = pos.size / 3 + vi + 1
                        face[i - 1] = vi - 1
                    }
                    // Triangulate the face as a fan.
                    for (i in 1 until face.size - 1) {
                        idx.add(face[0]); idx.add(face[i]); idx.add(face[i + 1])
                    }
                }
            }
        }
        if (pos.isEmpty() || idx.isEmpty()) throw IllegalStateException("This OBJ file has no faces.")
        val vc = pos.size / 3
        val mesh = Mesh(pos.toFloatArray(), FloatArray(pos.size), idx.toIntArray(), "OBJ model")
        if (hasNormals && nrm.size == pos.size) {
            mesh.normals = nrm.toFloatArray()
        } else {
            mesh.computeNormals()
        }
        return MeshOps.weld(mesh)
    }

    // ---------------------------------------------------------------- STL

    fun loadStl(bytes: ByteArray): Mesh {
        val positions = ArrayList<Float>()
        val indices = ArrayList<Int>()
        val binaryCount = if (bytes.size >= 84) {
            ByteBuffer.wrap(bytes, 80, 4).order(ByteOrder.LITTLE_ENDIAN).int
        } else 0
        if (binaryCount > 0 && 84L + binaryCount.toLong() * 50L == bytes.size.toLong()) {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            buf.position(84)
            for (t in 0 until binaryCount) {
                buf.float // normal
                buf.float
                buf.float
                for (v in 0 until 3) {
                    val base = positions.size / 3
                    positions.add(buf.float); positions.add(buf.float); positions.add(buf.float)
                    indices.add(base)
                }
                buf.short // attribute byte count
            }
        } else {
            val text = String(bytes, Charsets.UTF_8)
            val re = Regex("vertex\\s+([-+0-9.eE]+)\\s+([-+0-9.eE]+)\\s+([-+0-9.eE]+)")
            val coords = re.findAll(text).map {
                floatArrayOf(it.groupValues[1].toFloat(), it.groupValues[2].toFloat(), it.groupValues[3].toFloat())
            }.toList()
            for (i in 0 until coords.size - 2 step 3) {
                val base = positions.size / 3
                for (k in 0..2) {
                    positions.add(coords[i + k][0]); positions.add(coords[i + k][1]); positions.add(coords[i + k][2])
                    indices.add(base + k)
                }
            }
        }
        if (positions.isEmpty() || indices.isEmpty()) throw IllegalStateException("This STL file has no triangles.")
        val mesh = Mesh(positions.toFloatArray(), FloatArray(positions.size), indices.toIntArray(), "STL model")
        mesh.computeNormals()
        return MeshOps.weld(mesh)
    }

    // ---------------------------------------------------------------- offline sample

    /**
     * A closed lathe sculpture (a small vase with a shoulder) so the viewer, the
     * sculpt tools and every export can be tried with no network and no file.
     */
    fun sample(): Mesh {
        val rings = 56
        val sides = 48
        val positions = ArrayList<Float>()
        val indices = ArrayList<Int>()
        // Profile: (radius, y) from the bottom to the top.
        val profile = ArrayList<FloatArray>()
        for (r in 0..rings) {
            val t = r.toFloat() / rings
            val y = -0.5f + t
            val radius = 0.10f + 0.16f * sin(t * Math.PI * 1.20).toFloat() +
                0.035f * (1f - t) + 0.02f * sin(t * Math.PI * 5.0).toFloat() * (1f - t)
            profile.add(floatArrayOf(maxOf(0.02f, radius), y))
        }
        for (ring in profile) {
            for (s in 0 until sides) {
                val a = s.toFloat() / sides * 2f * Math.PI.toFloat()
                positions.add(cos(a) * ring[0])
                positions.add(ring[1])
                positions.add(sin(a) * ring[0])
            }
        }
        for (r in 0 until rings) {
            for (s in 0 until sides) {
                val a = r * sides + s
                val b = r * sides + (s + 1) % sides
                val c = (r + 1) * sides + s
                val d = (r + 1) * sides + (s + 1) % sides
                indices.add(a); indices.add(c); indices.add(b)
                indices.add(b); indices.add(c); indices.add(d)
            }
        }
        // Bottom cap.
        val bottomCenter = positions.size / 3
        positions.add(0f); positions.add(-0.5f); positions.add(0f)
        for (s in 0 until sides) {
            indices.add(bottomCenter); indices.add(s); indices.add((s + 1) % sides)
        }
        // Top cap.
        val topCenter = positions.size / 3
        positions.add(0f); positions.add(0.5f); positions.add(0f)
        val topBase = rings * sides
        for (s in 0 until sides) {
            indices.add(topCenter); indices.add(topBase + (s + 1) % sides); indices.add(topBase + s)
        }
        val mesh = Mesh(positions.toFloatArray(), FloatArray(positions.size), indices.toIntArray(), "Offline sample")
        mesh.computeNormals()
        return MeshOps.normalize(mesh)
    }
}
