package com.photo3d.app.export

import com.photo3d.app.mesh.Mesh
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.round
import kotlin.math.sqrt

/**
 * Writes the mesh as STL (for 3D printing and casting), OBJ (for Blender and
 * SculptForge) and GLB (glTF 2.0 binary). Callers pass a mesh that is already at
 * the wanted scale, so the units in the file are exactly what the user chose.
 */
object Exporter {

    private fun normal(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, cx: Float, cy: Float, cz: Float): FloatArray {
        val e1x = bx - ax; val e1y = by - ay; val e1z = bz - az
        val e2x = cx - ax; val e2y = cy - ay; val e2z = cz - az
        var nx = e1y * e2z - e1z * e2y
        var ny = e1z * e2x - e1x * e2z
        var nz = e1x * e2y - e1y * e2x
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        if (len > 1e-10f) { nx /= len; ny /= len; nz /= len } else { nx = 0f; ny = 1f; nz = 0f }
        return floatArrayOf(nx, ny, nz)
    }

    /** Binary STL. Units are the mesh units (use mm for printing). */
    fun writeStl(out: OutputStream, mesh: Mesh) {
        val header = ByteBuffer.allocate(84).order(ByteOrder.LITTLE_ENDIAN)
        val name = "Photo3D watertight model".toByteArray()
        header.put(name)
        header.put(ByteArray(80 - name.size))
        header.putInt(mesh.triangleCount)
        out.write(header.array())

        val tri = ByteBuffer.allocate(50).order(ByteOrder.LITTLE_ENDIAN)
        val p = mesh.positions
        val idx = mesh.indices
        var i = 0
        while (i + 2 < idx.size) {
            val a = idx[i] * 3
            val b = idx[i + 1] * 3
            val c = idx[i + 2] * 3
            val n = normal(
                p[a], p[a + 1], p[a + 2],
                p[b], p[b + 1], p[b + 2],
                p[c], p[c + 1], p[c + 2],
            )
            tri.clear()
            for (v in n) tri.putFloat(v)
            tri.putFloat(p[a]); tri.putFloat(p[a + 1]); tri.putFloat(p[a + 2])
            tri.putFloat(p[b]); tri.putFloat(p[b + 1]); tri.putFloat(p[b + 2])
            tri.putFloat(p[c]); tri.putFloat(p[c + 1]); tri.putFloat(p[c + 2])
            tri.putShort(0)
            out.write(tri.array())
            i += 3
        }
        out.flush()
    }

    /** Wavefront OBJ with one material colour. Units are the mesh units. */
    fun writeObj(out: OutputStream, mesh: Mesh, material: String, color: FloatArray) {
        val sb = StringBuilder(mesh.vertexCount * 48)
        sb.append("# Photo3D\n")
        sb.append("mtllib photo3d.mtl\n")
        sb.append("o photo3d\n")
        val p = mesh.positions
        val n = mesh.normals
        for (i in 0 until mesh.vertexCount) {
            sb.append("v ").append(f(p[i * 3])).append(' ').append(f(p[i * 3 + 1])).append(' ').append(f(p[i * 3 + 2])).append('\n')
        }
        for (i in 0 until mesh.vertexCount) {
            sb.append("vn ").append(f(n[i * 3])).append(' ').append(f(n[i * 3 + 1])).append(' ').append(f(n[i * 3 + 2])).append('\n')
        }
        sb.append("usemtl ").append(material).append('\n')
        val idx = mesh.indices
        var i = 0
        while (i + 2 < idx.size) {
            val a = idx[i] + 1
            val b = idx[i + 1] + 1
            val c = idx[i + 2] + 1
            sb.append("f ").append(a).append("//").append(a).append(' ')
                .append(b).append("//").append(b).append(' ')
                .append(c).append("//").append(c).append('\n')
            i += 3
        }
        out.write(sb.toString().toByteArray(Charsets.UTF_8))
        out.flush()
    }

    /** Material text that goes with writeObj. */
    fun mtlText(material: String, color: FloatArray, metallic: Float, roughness: Float): String = buildString {
        appendLine("# Photo3D material")
        appendLine("newmtl $material")
        appendLine("Kd ${f(color[0])} ${f(color[1])} ${f(color[2])}")
        appendLine("Ks ${f(0.25f + 0.5f * metallic)} ${f(0.25f + 0.5f * metallic)} ${f(0.25f + 0.5f * metallic)}")
        appendLine("Ns ${(2f + (1f - roughness) * 300f).toInt()}")
        appendLine("Pm ${f(metallic)}")
        appendLine("Pr ${f(roughness)}")
    }

    /** One ZIP file that carries both the OBJ and its material (photo3d.obj + photo3d.mtl). */
    fun writeObjWithMtl(out: OutputStream, mesh: Mesh, material: String, color: FloatArray, metallic: Float, roughness: Float) {
        val zip = java.util.zip.ZipOutputStream(out)
        zip.putNextEntry(java.util.zip.ZipEntry("photo3d.mtl"))
        zip.write(mtlText(material, color, metallic, roughness).toByteArray())
        zip.closeEntry()
        zip.putNextEntry(java.util.zip.ZipEntry("photo3d.obj"))
        val bytes = ByteArrayOutputStream()
        writeObj(bytes, mesh, material, color)
        zip.write(bytes.toByteArray())
        zip.closeEntry()
        zip.close()
        out.flush()
    }

    /**
     * Binary glTF 2.0 (GLB). Per the glTF spec the unit is the metre, so pass a mesh
     * scaled to metres (mm / 1000).
     */
    fun writeGlb(out: OutputStream, mesh: Mesh, material: String, color: FloatArray, metallic: Float, roughness: Float) {
        val vc = mesh.vertexCount
        val ic = mesh.indices.size
        val posBytes = vc * 12
        val nrmBytes = vc * 12
        val useShort = vc <= 65535
        val idxCompSize = if (useShort) 2 else 4
        val idxBytes = ic * idxCompSize
        val idxPad = (4 - idxBytes % 4) % 4
        val binLen = posBytes + nrmBytes + idxBytes + idxPad
        val bin = ByteBuffer.allocate(binLen).order(ByteOrder.LITTLE_ENDIAN)
        for (v in mesh.positions) bin.putFloat(v)
        for (v in mesh.normals) bin.putFloat(v)
        if (useShort) {
            for (v in mesh.indices) bin.putShort(v.toShort())
        } else {
            for (v in mesh.indices) bin.putInt(v)
        }
        repeat(idxPad) { bin.put(0) }

        val b = mesh.bounds()
        val json = JSONObject()
        json.put("asset", JSONObject().put("version", "2.0").put("generator", "Photo3D 2.0"))
        json.put("scene", 0)
        json.put("scenes", JSONArray().put(JSONObject().put("nodes", JSONArray().put(0))))
        json.put("nodes", JSONArray().put(JSONObject().put("mesh", 0).put("name", "Photo3D")))
        val attrs = JSONObject().put("POSITION", 0).put("NORMAL", 1)
        json.put(
            "meshes",
            JSONArray().put(
                JSONObject().put("name", "photo3d").put(
                    "primitives",
                    JSONArray().put(
                        JSONObject().put("attributes", attrs).put("indices", 2).put("material", 0).put("mode", 4),
                    ),
                ),
            ),
        )
        json.put(
            "materials",
            JSONArray().put(
                JSONObject().put("name", material).put(
                    "pbrMetallicRoughness",
                    JSONObject()
                        .put("baseColorFactor", JSONArray().put(color[0]).put(color[1]).put(color[2]).put(1.0))
                        .put("metallicFactor", metallic.toDouble())
                        .put("roughnessFactor", roughness.toDouble()),
                ),
            ),
        )
        json.put("buffers", JSONArray().put(JSONObject().put("byteLength", binLen)))
        json.put(
            "bufferViews",
            JSONArray()
                .put(JSONObject().put("buffer", 0).put("byteOffset", 0).put("byteLength", posBytes).put("target", 34962))
                .put(JSONObject().put("buffer", 0).put("byteOffset", posBytes).put("byteLength", nrmBytes).put("target", 34962))
                .put(JSONObject().put("buffer", 0).put("byteOffset", posBytes + nrmBytes).put("byteLength", ic * idxCompSize).put("target", 34963)),
        )
        val posAcc = JSONObject()
            .put("bufferView", 0).put("componentType", 5126).put("count", vc).put("type", "VEC3")
            .put("min", JSONArray().put(b[0].toDouble()).put(b[1].toDouble()).put(b[2].toDouble()))
            .put("max", JSONArray().put(b[3].toDouble()).put(b[4].toDouble()).put(b[5].toDouble()))
        val nrmAcc = JSONObject()
            .put("bufferView", 1).put("componentType", 5126).put("count", vc).put("type", "VEC3")
        val idxAcc = JSONObject()
            .put("bufferView", 2).put("componentType", if (useShort) 5123 else 5125).put("count", ic).put("type", "SCALAR")
        json.put("accessors", JSONArray().put(posAcc).put(nrmAcc).put(idxAcc))

        val jsonBytes = json.toString().toByteArray(Charsets.UTF_8)
        val jsonPad = (4 - jsonBytes.size % 4) % 4
        val total = 12 + 8 + jsonBytes.size + jsonPad + 8 + binLen
        val head = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        head.putInt(0x46546C67)
        head.putInt(2)
        head.putInt(total)
        head.putInt(jsonBytes.size + jsonPad)
        head.putInt(0x4E4F534A)
        head.put(jsonBytes)
        repeat(jsonPad) { head.put(0x20) }
        head.putInt(binLen)
        head.putInt(0x004E4942)
        head.put(bin.array())
        out.write(head.array())
        out.flush()
    }

    private fun f(value: Float): String {
        val r = round(value * 10000f) / 10000f
        return r.toString()
    }
}
