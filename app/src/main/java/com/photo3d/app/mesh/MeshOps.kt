package com.photo3d.app.mesh

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Mesh clean-up and casting helpers: normalize, weld, watertight, hollow, plinth, scale. */
object MeshOps {

    /** Center the model on the origin and scale it so its largest side is 1.0. */
    fun normalize(mesh: Mesh): Mesh {
        val b = mesh.bounds()
        val cx = (b[0] + b[3]) / 2f
        val cy = (b[1] + b[4]) / 2f
        val cz = (b[2] + b[5]) / 2f
        val size = max(b[3] - b[0], max(b[4] - b[1], b[5] - b[2]))
        if (size <= 1e-9f || !size.isFinite()) return mesh
        val s = 1f / size
        val p = mesh.positions
        var i = 0
        while (i < p.size) {
            p[i] = (p[i] - cx) * s
            p[i + 1] = (p[i + 1] - cy) * s
            p[i + 2] = (p[i + 2] - cz) * s
            i += 3
        }
        mesh.computeNormals()
        return mesh
    }

    /** Merge vertices at the same place, drop bad triangles, rebuild normals. */
    fun weld(mesh: Mesh, eps: Float = 1e-5f): Mesh {
        val p = mesh.positions
        val count = mesh.vertexCount
        val map = HashMap<Long, Int>(count * 2)
        val newPos = FloatArray(p.size)
        val remap = IntArray(count)
        var used = 0
        val inv = 1f / eps
        for (i in 0 until count) {
            val x = p[i * 3]
            val y = p[i * 3 + 1]
            val z = p[i * 3 + 2]
            val qx = (x * inv).roundToInt()
            val qy = (y * inv).roundToInt()
            val qz = (z * inv).roundToInt()
            val key = (qx.toLong() shl 42) xor (qy.toLong() shl 21) xor qz.toLong()
            val found = map[key]
            if (found != null) {
                remap[i] = found
            } else {
                map[key] = used
                remap[i] = used
                newPos[used * 3] = x
                newPos[used * 3 + 1] = y
                newPos[used * 3 + 2] = z
                used++
            }
        }
        val idx = IntArray(mesh.indices.size)
        var out = 0
        var i = 0
        while (i + 2 < mesh.indices.size) {
            val a = remap[mesh.indices[i]]
            val b = remap[mesh.indices[i + 1]]
            val c = remap[mesh.indices[i + 2]]
            if (a != b && b != c && a != c) {
                idx[out++] = a
                idx[out++] = b
                idx[out++] = c
            }
            i += 3
        }
        val result = Mesh(newPos.copyOf(used * 3), FloatArray(used * 3), idx.copyOf(out), mesh.name)
        result.computeNormals()
        return result
    }

    private fun edgeKey(a: Int, b: Int): Long {
        val lo = min(a, b)
        val hi = max(a, b)
        return (lo.toLong() shl 32) or hi.toLong()
    }

    /** A short text report about open edges and non-manifold edges. */
    fun report(mesh: Mesh): String {
        val edges = HashMap<Long, Int>()
        val idx = mesh.indices
        var i = 0
        while (i + 2 < idx.size) {
            val a = idx[i]
            val b = idx[i + 1]
            val c = idx[i + 2]
            for (k in longArrayOf(edgeKey(a, b), edgeKey(b, c), edgeKey(c, a))) {
                edges[k] = (edges[k] ?: 0) + 1
            }
            i += 3
        }
        var open = 0
        var nonManifold = 0
        for (count in edges.values) {
            if (count == 1) open++
            else if (count > 2) nonManifold++
        }
        return if (open == 0 && nonManifold == 0) {
            "Closed watertight mesh (${mesh.triangleCount} triangles)"
        } else {
            "Open edges: $open, non-manifold edges: $nonManifold"
        }
    }

    /**
     * Weld the mesh, fill every open hole with a fan, and report the result.
     * Closed meshes pass through unchanged (apart from the weld).
     */
    fun makeWatertight(input: Mesh): Pair<Mesh, String> {
        val mesh = weld(input)
        val idx = mesh.indices
        val edges = HashMap<Long, Int>()
        var i = 0
        while (i + 2 < idx.size) {
            val a = idx[i]
            val b = idx[i + 1]
            val c = idx[i + 2]
            for (k in longArrayOf(edgeKey(a, b), edgeKey(b, c), edgeKey(c, a))) {
                edges[k] = (edges[k] ?: 0) + 1
            }
            i += 3
        }
        // Directed boundary edges, in triangle winding order.
        val next = HashMap<Int, Int>()
        val starts = ArrayList<Int>()
        i = 0
        while (i + 2 < idx.size) {
            val tri = intArrayOf(idx[i], idx[i + 1], idx[i + 2])
            for (e in 0 until 3) {
                val a = tri[e]
                val b = tri[(e + 1) % 3]
                if (edges[edgeKey(a, b)] == 1 && !next.containsKey(a)) {
                    next[a] = b
                    starts.add(a)
                }
            }
            i += 3
        }
        if (starts.isEmpty()) {
            val result = mesh
            result.computeNormals()
            return result to report(result)
        }

        val pos = mesh.positions.toMutableList()
        val newIdx = ArrayList<Int>(idx.size + starts.size * 9)
        for (k in idx) newIdx.add(k)
        val visited = HashSet<Int>()
        var filled = 0
        for (start in starts) {
            if (visited.contains(start)) continue
            val loop = ArrayList<Int>()
            var cur = start
            var guard = 0
            while (!visited.contains(cur) && guard < 100000) {
                visited.add(cur)
                loop.add(cur)
                val n = next[cur] ?: break
                cur = n
                guard++
            }
            if (loop.size < 3) continue
            // Centroid vertex for the hole.
            var cx = 0f
            var cy = 0f
            var cz = 0f
            for (v in loop) {
                cx += pos[v * 3]
                cy += pos[v * 3 + 1]
                cz += pos[v * 3 + 2]
            }
            cx /= loop.size
            cy /= loop.size
            cz /= loop.size
            val center = pos.size / 3
            pos.add(cx); pos.add(cy); pos.add(cz)
            // Each boundary edge a->b gets the fill triangle b, a, center.
            for (e in loop.indices) {
                val a = loop[e]
                val b = loop[(e + 1) % loop.size]
                newIdx.add(b); newIdx.add(a); newIdx.add(center)
            }
            filled++
        }
        val result = Mesh(pos.toFloatArray(), FloatArray(pos.size), newIdx.toIntArray(), mesh.name)
        result.computeNormals()
        val text = if (filled > 0) {
            "Filled $filled hole(s). " + report(result)
        } else {
            report(result)
        }
        return result to text
    }

    /**
     * Make a hollow shell for casting: an inner wall is added [thickness] below the
     * surface (in model units, where the model is 1.0 tall) with the faces turned inward.
     */
    fun hollow(input: Mesh, thickness: Float): Mesh {
        val mesh = if (report(input).startsWith("Closed")) input else makeWatertight(input).first
        val count = mesh.vertexCount
        val pos = FloatArray(count * 6)
        val nrm = FloatArray(count * 6)
        val p = mesh.positions
        val n = mesh.normals
        for (i in 0 until count) {
            val x = p[i * 3]
            val y = p[i * 3 + 1]
            val z = p[i * 3 + 2]
            val nx = n[i * 3]
            val ny = n[i * 3 + 1]
            val nz = n[i * 3 + 2]
            // Outer shell.
            pos[i * 3] = x; pos[i * 3 + 1] = y; pos[i * 3 + 2] = z
            nrm[i * 3] = nx; nrm[i * 3 + 1] = ny; nrm[i * 3 + 2] = nz
            // Inner shell, moved inward along the normal.
            val j = (i + count) * 3
            pos[j] = x - nx * thickness
            pos[j + 1] = y - ny * thickness
            pos[j + 2] = z - nz * thickness
            nrm[j] = -nx; nrm[j + 1] = -ny; nrm[j + 2] = -nz
        }
        val idx = IntArray(mesh.indices.size * 2)
        System.arraycopy(mesh.indices, 0, idx, 0, mesh.indices.size)
        var o = mesh.indices.size
        var i = 0
        while (i + 2 < mesh.indices.size) {
            idx[o++] = mesh.indices[i] + count
            idx[o++] = mesh.indices[i + 2] + count
            idx[o++] = mesh.indices[i + 1] + count
            i += 3
        }
        val result = Mesh(pos, nrm, idx, mesh.name)
        result.computeNormals()
        return result
    }

    /** Add a closed two-step plinth under the model. The top step touches the model. */
    fun addPlinth(input: Mesh, height: Float = 0.16f): Mesh {
        val b = input.bounds()
        val cx = (b[0] + b[3]) / 2f
        val cz = (b[2] + b[5]) / 2f
        val sx = max(0.06f, (b[3] - b[0]) * 1.20f)
        val sz = max(0.06f, (b[5] - b[2]) * 1.20f)
        val top = b[1] + 0.012f

        val positions = ArrayList<Float>()
        val indices = ArrayList<Int>()
        for (k in input.indices) indices.add(k)
        for (f in input.positions) positions.add(f)

        fun box(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float) {
            val faces = arrayOf(
                // top (+Y)
                floatArrayOf(x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0),
                // bottom (-Y)
                floatArrayOf(x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1),
                // front (+Z)
                floatArrayOf(x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1),
                // back (-Z)
                floatArrayOf(x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0),
                // right (+X)
                floatArrayOf(x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1),
                // left (-X)
                floatArrayOf(x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0),
            )
            for (f in faces) {
                val base = positions.size / 3
                for (v in f) positions.add(v)
                indices.add(base); indices.add(base + 1); indices.add(base + 2)
                indices.add(base); indices.add(base + 2); indices.add(base + 3)
            }
        }

        val lower = height
        val upper = height * 0.62f
        // Lower, wider step.
        box(cx - sx * 0.56f, top - lower, cz - sz * 0.56f, cx + sx * 0.56f, top - upper + 0.01f, cz + sz * 0.56f)
        // Upper, narrower step.
        box(cx - sx * 0.50f, top - upper, cz - sz * 0.50f, cx + sx * 0.50f, top, cz + sz * 0.50f)

        val result = Mesh(
            positions.toFloatArray(),
            FloatArray(positions.size),
            indices.toIntArray(),
            input.name,
        )
        result.computeNormals()
        return result
    }

    /** Copy of the mesh scaled so its height is exactly [heightUnits] (mm or cm). */
    fun scaledToHeight(input: Mesh, heightUnits: Float): Mesh {
        val b = input.bounds()
        val h = b[4] - b[1]
        if (h <= 1e-9f) return input.copy()
        val s = heightUnits / h
        val p = input.positions.copyOf()
        var i = 0
        while (i < p.size) {
            p[i] *= s
            p[i + 1] *= s
            p[i + 2] *= s
            i += 3
        }
        // Move the model so its bottom sits at zero on the print bed.
        val shiftY = -b[1] * s
        i = 1
        while (i < p.size) {
            p[i] += shiftY
            i += 3
        }
        return Mesh(p, input.normals.copyOf(), input.indices.copyOf(), input.name)
    }

    /** Bounds helper for the UI: returns "W x H x D" in the chosen unit. */
    fun sizeText(mesh: Mesh, heightMm: Float, unit: String): String {
        val b = mesh.bounds()
        val h = b[4] - b[1]
        if (h <= 1e-9f) return "—"
        val f = heightMm / h
        val w = (b[3] - b[0]) * f
        val d = (b[5] - b[2]) * f
        val k = if (unit == "cm") 0.1f else 1f
        return String.format(java.util.Locale.US, "%.1f × %.1f × %.1f %s", w * k, heightMm * k, d * k, unit)
    }

    /** Distance between two points, used by tests and tools. */
    fun length(x: Float, y: Float, z: Float): Float = sqrt(x * x + y * y + z * z)
}
