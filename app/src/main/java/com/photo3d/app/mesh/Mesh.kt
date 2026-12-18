package com.photo3d.app.mesh

import kotlin.math.sqrt

/**
 * A triangle mesh with one normal per vertex. Positions and normals are kept in the
 * same order, so sculpt strokes can edit positions in place.
 */
class Mesh(
    var positions: FloatArray,
    var normals: FloatArray,
    var indices: IntArray,
    val name: String = "model",
    /** Optional per-vertex RGB colours (3 floats per vertex), from photos or AI ideas. */
    var colors: FloatArray? = null,
) {
    val vertexCount: Int get() = positions.size / 3
    val triangleCount: Int get() = indices.size / 3

    /** minX, minY, minZ, maxX, maxY, maxZ */
    fun bounds(): FloatArray {
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var maxZ = -Float.MAX_VALUE
        val p = positions
        var i = 0
        while (i < p.size) {
            val x = p[i]
            val y = p[i + 1]
            val z = p[i + 2]
            if (x < minX) minX = x
            if (y < minY) minY = y
            if (z < minZ) minZ = z
            if (x > maxX) maxX = x
            if (y > maxY) maxY = y
            if (z > maxZ) maxZ = z
            i += 3
        }
        if (minX > maxX) return floatArrayOf(0f, 0f, 0f, 1f, 1f, 1f)
        return floatArrayOf(minX, minY, minZ, maxX, maxY, maxZ)
    }

    /** Area-weighted smooth normals from the triangle winding. */
    fun computeNormals() {
        val n = FloatArray(positions.size)
        val p = positions
        val idx = indices
        var i = 0
        while (i + 2 < idx.size) {
            val a = idx[i] * 3
            val b = idx[i + 1] * 3
            val c = idx[i + 2] * 3
            val e1x = p[b] - p[a]
            val e1y = p[b + 1] - p[a + 1]
            val e1z = p[b + 2] - p[a + 2]
            val e2x = p[c] - p[a]
            val e2y = p[c + 1] - p[a + 1]
            val e2z = p[c + 2] - p[a + 2]
            val nx = e1y * e2z - e1z * e2y
            val ny = e1z * e2x - e1x * e2z
            val nz = e1x * e2y - e1y * e2x
            n[a] += nx; n[a + 1] += ny; n[a + 2] += nz
            n[b] += nx; n[b + 1] += ny; n[b + 2] += nz
            n[c] += nx; n[c + 1] += ny; n[c + 2] += nz
            i += 3
        }
        var v = 0
        while (v < n.size) {
            val x = n[v]
            val y = n[v + 1]
            val z = n[v + 2]
            val len = sqrt(x * x + y * y + z * z)
            if (len > 1e-12f) {
                n[v] = x / len
                n[v + 1] = y / len
                n[v + 2] = z / len
            } else {
                n[v] = 0f
                n[v + 1] = 1f
                n[v + 2] = 0f
            }
            v += 3
        }
        normals = n
    }

    /** position(3) + normal(3) per vertex, 6 floats per vertex. */
    fun interleaved(): FloatArray {
        val count = vertexCount
        val out = FloatArray(count * 6)
        var o = 0
        for (i in 0 until count) {
            out[o++] = positions[i * 3]
            out[o++] = positions[i * 3 + 1]
            out[o++] = positions[i * 3 + 2]
            out[o++] = normals[i * 3]
            out[o++] = normals[i * 3 + 1]
            out[o++] = normals[i * 3 + 2]
        }
        return out
    }

    fun copy(): Mesh = Mesh(positions.copyOf(), normals.copyOf(), indices.copyOf(), name, colors?.copyOf())
}
