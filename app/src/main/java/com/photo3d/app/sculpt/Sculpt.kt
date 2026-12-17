package com.photo3d.app.sculpt

import com.photo3d.app.mesh.Mesh
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** The sculpt tools. Orbit only turns the camera; the rest change the mesh. */
enum class SculptTool(val label: String) {
    ORBIT("Orbit"),
    SMOOTH("Smooth"),
    PUSH_PULL("Push/Pull"),
    CARVE("Carve"),
    FLATTEN("Flatten"),
    PINCH("Pinch"),
    INFLATE("Inflate");

    val editsMesh: Boolean get() = this != ORBIT
}

/** Where the brush ray hit the surface, in mesh local space. */
class BrushHit(val point: FloatArray, val normal: FloatArray)

/**
 * CPU sculpting: finds the surface under the finger and moves the vertices inside
 * the brush. All coordinates are mesh-local; the mesh sits on the origin and is
 * about 1.0 unit tall.
 */
class SculptEngine {

    private var neighborStart = IntArray(0)
    private var neighborList = IntArray(0)
    private var preparedFor: Mesh? = null

    fun prepare(mesh: Mesh) {
        preparedFor = mesh
        val vc = mesh.vertexCount
        val idx = mesh.indices
        val degree = IntArray(vc)
        var i = 0
        while (i + 2 < idx.size) {
            val a = idx[i]
            val b = idx[i + 1]
            val c = idx[i + 2]
            degree[a] += 2; degree[b] += 2; degree[c] += 2
            i += 3
        }
        val start = IntArray(vc + 1)
        for (v in 0 until vc) start[v + 1] = start[v] + degree[v]
        val cursor = start.copyOf()
        val list = IntArray(start[vc])
        i = 0
        while (i + 2 < idx.size) {
            val a = idx[i]
            val b = idx[i + 1]
            val c = idx[i + 2]
            list[cursor[a]++] = b; list[cursor[a]++] = c
            list[cursor[b]++] = c; list[cursor[b]++] = a
            list[cursor[c]++] = a; list[cursor[c]++] = b
            i += 3
        }
        neighborStart = start
        neighborList = list
    }

    /** Nearest triangle hit along a ray, or null. */
    fun raycast(mesh: Mesh, origin: FloatArray, dir: FloatArray): BrushHit? {
        val p = mesh.positions
        val idx = mesh.indices
        var bestT = Float.MAX_VALUE
        var bestA = -1
        var bestB = -1
        var bestC = -1
        val ox = origin[0]; val oy = origin[1]; val oz = origin[2]
        val dx = dir[0]; val dy = dir[1]; val dz = dir[2]
        var i = 0
        while (i + 2 < idx.size) {
            val ai = idx[i] * 3
            val bi = idx[i + 1] * 3
            val ci = idx[i + 2] * 3
            val ax = p[ai]; val ay = p[ai + 1]; val az = p[ai + 2]
            val bx = p[bi]; val by = p[bi + 1]; val bz = p[bi + 2]
            val cx = p[ci]; val cy = p[ci + 1]; val cz = p[ci + 2]
            val e1x = bx - ax; val e1y = by - ay; val e1z = bz - az
            val e2x = cx - ax; val e2y = cy - ay; val e2z = cz - az
            val hx = dy * e2z - dz * e2y
            val hy = dz * e2x - dx * e2z
            val hz = dx * e2y - dy * e2x
            val a = e1x * hx + e1y * hy + e1z * hz
            if (abs(a) < 1e-10f) { i += 3; continue }
            val f = 1f / a
            val sx = ox - ax; val sy = oy - ay; val sz = oz - az
            val u = f * (sx * hx + sy * hy + sz * hz)
            if (u < 0f || u > 1f) { i += 3; continue }
            val qx = sy * e1z - sz * e1y
            val qy = sz * e1x - sx * e1z
            val qz = sx * e1y - sy * e1x
            val v = f * (dx * qx + dy * qy + dz * qz)
            if (v < 0f || u + v > 1f) { i += 3; continue }
            val t = f * (e2x * qx + e2y * qy + e2z * qz)
            if (t > 1e-5f && t < bestT) {
                bestT = t
                bestA = ai
                bestB = bi
                bestC = ci
            }
            i += 3
        }
        if (bestA < 0) return null
        val ax = p[bestA]; val ay = p[bestA + 1]; val az = p[bestA + 2]
        val e1x = p[bestB] - ax; val e1y = p[bestB + 1] - ay; val e1z = p[bestB + 2] - az
        val e2x = p[bestC] - ax; val e2y = p[bestC + 1] - ay; val e2z = p[bestC + 2] - az
        var nx = e1y * e2z - e1z * e2y
        var ny = e1z * e2x - e1x * e2z
        var nz = e1x * e2y - e1y * e2x
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        if (len > 1e-9f) { nx /= len; ny /= len; nz /= len }
        if (dx * nx + dy * ny + dz * nz > 0f) { nx = -nx; ny = -ny; nz = -nz }
        return BrushHit(
            floatArrayOf(ox + dx * bestT, oy + dy * bestT, oz + dz * bestT),
            floatArrayOf(nx, ny, nz),
        )
    }

    /**
     * Apply one brush dab. Returns true when the mesh changed.
     * @param radius brush radius in mesh-local units
     * @param strength 0..1.5, from the UI slider
     */
    fun apply(
        mesh: Mesh,
        tool: SculptTool,
        hit: BrushHit,
        radius: Float,
        strength: Float,
        invert: Boolean,
    ): Boolean {
        if (!tool.editsMesh || radius <= 1e-6f) return false
        if (preparedFor !== mesh) prepare(mesh)
        val p = mesh.positions
        val nrm = mesh.normals
        val vc = mesh.vertexCount
        val hx = hit.point[0]; val hy = hit.point[1]; val hz = hit.point[2]
        val hnx = hit.normal[0]; val hny = hit.normal[1]; val hnz = hit.normal[2]
        val r2 = radius * radius

        // Collect the vertices inside the brush.
        val affected = IntArray(vc)
        val weights = FloatArray(vc)
        var found = 0
        val minX = hx - radius; val maxX = hx + radius
        val minY = hy - radius; val maxY = hy + radius
        val minZ = hz - radius; val maxZ = hz + radius
        for (v in 0 until vc) {
            val x = p[v * 3]
            val y = p[v * 3 + 1]
            val z = p[v * 3 + 2]
            if (x < minX || x > maxX || y < minY || y > maxY || z < minZ || z > maxZ) continue
            val dx = x - hx
            val dy = y - hy
            val dz = z - hz
            val d2 = dx * dx + dy * dy + dz * dz
            if (d2 >= r2) continue
            // Do not reach through to the far side: keep the front half of the brush.
            if (dx * hnx + dy * hny + dz * hnz < -radius * 0.8f) continue
            val t = 1f - sqrt(d2) / radius
            affected[found] = v
            weights[found] = t * t * (3f - 2f * t)
            found++
        }
        if (found == 0) return false

        val delta = FloatArray(found * 3)
        when (tool) {
            SculptTool.SMOOTH -> {
                val avg = FloatArray(vc * 3)
                for (k in 0 until found) {
                    val v = affected[k]
                    val s = neighborStart[v]
                    val e = neighborStart[v + 1]
                    if (e <= s) continue
                    var ax = 0f; var ay = 0f; var az = 0f
                    for (j in s until e) {
                        val nb = neighborList[j] * 3
                        ax += p[nb]; ay += p[nb + 1]; az += p[nb + 2]
                    }
                    val cnt = (e - s).toFloat()
                    avg[v * 3] = ax / cnt
                    avg[v * 3 + 1] = ay / cnt
                    avg[v * 3 + 2] = az / cnt
                }
                val amt = strength * 0.75f
                for (k in 0 until found) {
                    val v = affected[k]
                    val w = weights[k] * amt
                    delta[k * 3] = (avg[v * 3] - p[v * 3]) * w
                    delta[k * 3 + 1] = (avg[v * 3 + 1] - p[v * 3 + 1]) * w
                    delta[k * 3 + 2] = (avg[v * 3 + 2] - p[v * 3 + 2]) * w
                }
            }

            SculptTool.PUSH_PULL -> {
                val sign = if (invert) -1f else 1f
                val amt = strength * radius * 0.28f * sign
                for (k in 0 until found) {
                    val w = weights[k] * amt
                    delta[k * 3] = hnx * w
                    delta[k * 3 + 1] = hny * w
                    delta[k * 3 + 2] = hnz * w
                }
            }

            SculptTool.CARVE -> {
                val sign = if (invert) 1f else -1f
                for (k in 0 until found) {
                    val w0 = weights[k]
                    val w = w0 * w0 * strength * radius * 0.36f * sign
                    delta[k * 3] = hnx * w
                    delta[k * 3 + 1] = hny * w
                    delta[k * 3 + 2] = hnz * w
                }
            }

            SculptTool.FLATTEN -> {
                val amt = strength * 0.45f
                for (k in 0 until found) {
                    val v = affected[k]
                    val px = p[v * 3] - hx
                    val py = p[v * 3 + 1] - hy
                    val pz = p[v * 3 + 2] - hz
                    val dist = px * hnx + py * hny + pz * hnz
                    val w = -dist * weights[k] * amt
                    delta[k * 3] = hnx * w
                    delta[k * 3 + 1] = hny * w
                    delta[k * 3 + 2] = hnz * w
                }
            }

            SculptTool.PINCH -> {
                val amt = strength * 0.35f
                for (k in 0 until found) {
                    val v = affected[k]
                    val ddx = hx - p[v * 3]
                    val ddy = hy - p[v * 3 + 1]
                    val ddz = hz - p[v * 3 + 2]
                    // Only the part along the surface (tangent plane) pulls in.
                    val along = ddx * hnx + ddy * hny + ddz * hnz
                    val tx = ddx - hnx * along
                    val ty = ddy - hny * along
                    val tz = ddz - hnz * along
                    val w = weights[k] * amt
                    delta[k * 3] = tx * w
                    delta[k * 3 + 1] = ty * w
                    delta[k * 3 + 2] = tz * w
                }
            }

            SculptTool.INFLATE -> {
                val sign = if (invert) -1f else 1f
                val amt = strength * radius * 0.22f * sign
                for (k in 0 until found) {
                    val v = affected[k]
                    val w = weights[k] * amt
                    delta[k * 3] = nrm[v * 3] * w
                    delta[k * 3 + 1] = nrm[v * 3 + 1] * w
                    delta[k * 3 + 2] = nrm[v * 3 + 2] * w
                }
            }

            SculptTool.ORBIT -> return false
        }

        for (k in 0 until found) {
            val v = affected[k] * 3
            p[v] += delta[k * 3]
            p[v + 1] += delta[k * 3 + 1]
            p[v + 2] += delta[k * 3 + 2]
        }
        mesh.computeNormals()
        return true
    }

    /** Clamp helper for callers. */
    fun clampStrength(v: Float): Float = max(0f, min(1.5f, v))
}
