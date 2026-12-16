package com.photo3d.app.export

import android.graphics.Bitmap
import com.photo3d.app.mesh.Mesh
import java.io.BufferedOutputStream
import java.io.BufferedWriter
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.sqrt

/**
 * Writes the sculpted model as OBJ (+ MTL + texture, inside one ZIP) or as a binary STL.
 */
object Exporter {

    private const val OBJ_NAME = "photo3d-model.obj"
    private const val MTL_NAME = "photo3d-model.mtl"
    private const val TEX_NAME = "photo3d-texture.png"

    fun writeObjZip(
        out: OutputStream,
        mesh: Mesh,
        texture: Bitmap,
        clay: FloatArray = floatArrayOf(0.93f, 0.90f, 0.84f),
    ) {
        ZipOutputStream(BufferedOutputStream(out)).use { zip ->
            zip.putNextEntry(ZipEntry(MTL_NAME))
            zip.write(mtl(clay).toByteArray())
            zip.closeEntry()

            zip.putNextEntry(ZipEntry(OBJ_NAME))
            val writer = BufferedWriter(OutputStreamWriter(zip, Charsets.UTF_8), 1 shl 16)
            writeObjText(writer, mesh)
            writer.flush()
            zip.closeEntry()

            zip.putNextEntry(ZipEntry(TEX_NAME))
            texture.compress(Bitmap.CompressFormat.PNG, 90, zip)
            zip.closeEntry()
        }
    }

    private fun writeObjText(buffered: java.io.Writer, mesh: Mesh) {
        buffered.write("# Photo3D - sculpted relief on a base\n")
        buffered.write("mtllib $MTL_NAME\n")

        val count = mesh.vertexCount
        for (i in 0 until count) {
            buffered.write("v ${f(mesh.positions[i * 3])} ${f(mesh.positions[i * 3 + 1])} ${f(mesh.positions[i * 3 + 2])}\n")
        }
        for (i in 0 until count) {
            buffered.write("vt ${f(mesh.uvs[i * 2])} ${f(mesh.uvs[i * 2 + 1])}\n")
        }
        for (i in 0 until count) {
            buffered.write("vn ${f(mesh.normals[i * 3])} ${f(mesh.normals[i * 3 + 1])} ${f(mesh.normals[i * 3 + 2])}\n")
        }

        val names = arrayOf("front", "back", "rim", "plinth")
        val materials = arrayOf("photo", "clay", "rim", "plinth")
        var at = 0
        for (g in 0 until 4) {
            val tris = mesh.groups[g]
            if (tris == 0) continue
            buffered.write("g ${names[g]}\nusemtl ${materials[g]}\n")
            for (t in 0 until tris) {
                val a = mesh.indices[at] + 1
                val b = mesh.indices[at + 1] + 1
                val c = mesh.indices[at + 2] + 1
                buffered.write("f $a/$a/$a $b/$b/$b $c/$c/$c\n")
                at += 3
            }
        }
        buffered.flush()
    }

    private fun mtl(clay: FloatArray): String = buildString {
        fun c(v: Float) = f(v.coerceIn(0f, 1f))
        appendLine("# Photo3D materials")
        appendLine("newmtl photo")
        appendLine("Kd 1.000 1.000 1.000")
        appendLine("Ka 0.100 0.100 0.100")
        appendLine("Ks 0.050 0.050 0.050")
        appendLine("Ns 24")
        appendLine("map_Kd $TEX_NAME")
        appendLine()
        appendLine("newmtl clay")
        appendLine("Kd ${c(clay[0])} ${c(clay[1])} ${c(clay[2])}")
        appendLine("Ka 0.100 0.090 0.080")
        appendLine("Ks 0.040 0.040 0.040")
        appendLine("Ns 18")
        appendLine()
        appendLine("newmtl rim")
        appendLine("Kd ${c(clay[0] * 0.55f)} ${c(clay[1] * 0.55f)} ${c(clay[2] * 0.55f)}")
        appendLine("Ka 0.080 0.080 0.080")
        appendLine("Ks 0.020 0.020 0.020")
        appendLine("Ns 10")
        appendLine()
        appendLine("newmtl plinth")
        appendLine("Kd 0.155 0.165 0.180")
        appendLine("Ka 0.060 0.060 0.060")
        appendLine("Ks 0.030 0.030 0.030")
        appendLine("Ns 12")
    }

    /** Binary STL, triangles only. Good for 3D printing and most 3D apps. */
    fun writeStl(out: OutputStream, mesh: Mesh) {
        val header = ByteBuffer.allocate(84).order(ByteOrder.LITTLE_ENDIAN)
        val name = "Photo3D sculpted model".toByteArray()
        header.put(name)
        header.put(ByteArray(80 - name.size))
        header.putInt(mesh.groups.sum())
        out.write(header.array())

        val tri = ByteBuffer.allocate(50).order(ByteOrder.LITTLE_ENDIAN)
        val pos = mesh.positions
        val idx = mesh.indices
        var i = 0
        while (i < idx.size) {
            val a = idx[i] * 3
            val b = idx[i + 1] * 3
            val c = idx[i + 2] * 3
            val n = normal(
                pos[a], pos[a + 1], pos[a + 2],
                pos[b], pos[b + 1], pos[b + 2],
                pos[c], pos[c + 1], pos[c + 2],
            )
            tri.clear()
            for (v in n) tri.putFloat(v)
            tri.putFloat(pos[a]); tri.putFloat(pos[a + 1]); tri.putFloat(pos[a + 2])
            tri.putFloat(pos[b]); tri.putFloat(pos[b + 1]); tri.putFloat(pos[b + 2])
            tri.putFloat(pos[c]); tri.putFloat(pos[c + 1]); tri.putFloat(pos[c + 2])
            tri.putShort(0)
            out.write(tri.array())
            i += 3
        }
        out.flush()
    }

    private fun normal(
        ax: Float, ay: Float, az: Float,
        bx: Float, by: Float, bz: Float,
        cx: Float, cy: Float, cz: Float,
    ): FloatArray {
        val e1x = bx - ax; val e1y = by - ay; val e1z = bz - az
        val e2x = cx - ax; val e2y = cy - ay; val e2z = cz - az
        var nx = e1y * e2z - e1z * e2y
        var ny = e1z * e2x - e1x * e2z
        var nz = e1x * e2y - e1y * e2x
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        if (len > 1e-8f) {
            nx /= len; ny /= len; nz /= len
        }
        return floatArrayOf(nx, ny, nz)
    }

    private fun f(value: Float): String {
        val rounded = kotlin.math.round(value * 10000f) / 10000f
        return rounded.toString()
    }
}
