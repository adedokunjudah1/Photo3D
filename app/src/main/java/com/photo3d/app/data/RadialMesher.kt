package com.photo3d.app.data

import com.photo3d.app.mesh.Mesh
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Fits a closed, sphere-topology mesh around a sparse point cloud.
 * Rays from the cloud centre hit the sculpture at one radius (busts, vases,
 * statues and heads are like this), which gives a watertight mesh with no
 * external meshing library.
 */
object RadialMesher {
    private const val N_THETA = 72
    private const val N_PHI = 36

    fun build(points: FloatArray, pointColors: FloatArray, name: String): Mesh {
        val count = points.size / 3
        var cx = 0f; var cy = 0f; var cz = 0f
        for (i in 0 until count) {
            cx += points[i * 3]; cy += points[i * 3 + 1]; cz += points[i * 3 + 2]
        }
        cx /= count; cy /= count; cz /= count

        val sumR = FloatArray(N_THETA * N_PHI)
        val sumC = FloatArray(N_THETA * N_PHI * 3)
        val bins = IntArray(N_THETA * N_PHI)
        val filled = BooleanArray(N_THETA * N_PHI)

        for (i in 0 until count) {
            val dx = points[i * 3] - cx
            val dy = points[i * 3 + 1] - cy
            val dz = points[i * 3 + 2] - cz
            val r = sqrt(dx * dx + dy * dy + dz * dz)
            if (r < 1e-5f) continue
            var theta = atan2(dz, dx)
            if (theta < 0f) theta += (2f * PI).toFloat()
            val ti = ((theta / (2f * PI).toFloat()) * N_THETA).toInt().coerceIn(0, N_THETA - 1)
            val phi = acos((dy / r).coerceIn(-1f, 1f))
            val pi = ((phi / PI.toFloat()) * N_PHI).toInt().coerceIn(0, N_PHI - 1)
            val id = pi * N_THETA + ti
            sumR[id] += r
            sumC[id * 3] += pointColors[i * 3]
            sumC[id * 3 + 1] += pointColors[i * 3 + 1]
            sumC[id * 3 + 2] += pointColors[i * 3 + 2]
            bins[id]++
        }

        val radius = FloatArray(N_THETA * N_PHI)
        val color = FloatArray(N_THETA * N_PHI * 3)
        var filledCount = 0
        for (id in 0 until N_THETA * N_PHI) {
            if (bins[id] > 0) {
                radius[id] = sumR[id] / bins[id]
                color[id * 3] = sumC[id * 3] / bins[id]
                color[id * 3 + 1] = sumC[id * 3 + 1] / bins[id]
                color[id * 3 + 2] = sumC[id * 3 + 2] / bins[id]
                filled[id] = true
                filledCount++
            }
        }

        // Fill empty bins from filled neighbours so every part of the surface has a radius.
        repeat(12) {
            if (filledCount == N_THETA * N_PHI) return@repeat
            val newFilled = filled.copyOf()
            for (pi in 0 until N_PHI) {
                for (ti in 0 until N_THETA) {
                    val id = pi * N_THETA + ti
                    if (filled[id]) continue
                    var rSum = 0f; var cR = 0f; var cG = 0f; var cB = 0f; var cnt = 0
                    for (dp in listOf(-1, 0, 1)) {
                        val np = pi + dp
                        if (np < 0 || np >= N_PHI) continue
                        for (dt in listOf(-1, 0, 1)) {
                            if (dp == 0 && dt == 0) continue
                            val nt = (ti + dt + N_THETA) % N_THETA
                            val nid = np * N_THETA + nt
                            if (!filled[nid]) continue
                            rSum += radius[nid]
                            cR += color[nid * 3]; cG += color[nid * 3 + 1]; cB += color[nid * 3 + 2]
                            cnt++
                        }
                    }
                    if (cnt > 0) {
                        radius[id] = rSum / cnt
                        color[id * 3] = cR / cnt
                        color[id * 3 + 1] = cG / cnt
                        color[id * 3 + 2] = cB / cnt
                        newFilled[id] = true
                    }
                }
            }
            for (id in 0 until N_THETA * N_PHI) {
                if (newFilled[id] && !filled[id]) {
                    filled[id] = true
                    filledCount++
                }
            }
        }
        for (id in 0 until N_THETA * N_PHI) {
            if (!filled[id]) {
                radius[id] = 0.5f
                color[id * 3] = 0.6f; color[id * 3 + 1] = 0.6f; color[id * 3 + 2] = 0.6f
            }
        }

        // Light smoothing (1 pass) to remove bin steps but keep shape.
        val smoothR = radius.copyOf()
        for (pi in 1 until N_PHI - 1) {
            for (ti in 0 until N_THETA) {
                val id = pi * N_THETA + ti
                val l = pi * N_THETA + (ti + N_THETA - 1) % N_THETA
                val r = pi * N_THETA + (ti + 1) % N_THETA
                val u = (pi - 1) * N_THETA + ti
                val d = (pi + 1) * N_THETA + ti
                smoothR[id] = radius[id] * 0.4f + (radius[l] + radius[r] + radius[u] + radius[d]) * 0.15f
            }
        }
        System.arraycopy(smoothR, 0, radius, 0, radius.size)

        // Vertices: 2 poles + (N_PHI - 1) rings of N_THETA.
        val rings = N_PHI - 1
        val vertCount = 2 + rings * N_THETA
        val positions = FloatArray(vertCount * 3)
        val colors = FloatArray(vertCount * 3)

        // Top pole.
        var topR = 0f
        val botR = 0f
        var bottomR = 0f
        for (ti in 0 until N_THETA) {
            topR += radius[1 * N_THETA + ti]
            bottomR += radius[(N_PHI - 2) * N_THETA + ti]
        }
        topR = (topR / N_THETA) * 0.92f
        val bR = (bottomR / N_THETA) * 0.92f
        positions[0] = cx; positions[1] = cy + topR; positions[2] = cz
        colors[0] = color[N_THETA * 3]; colors[1] = color[N_THETA * 3 + 1]; colors[2] = color[N_THETA * 3 + 2]

        // Bottom pole.
        val botIdx = 1 + rings * N_THETA
        positions[botIdx * 3] = cx; positions[botIdx * 3 + 1] = cy - bR; positions[botIdx * 3 + 2] = cz
        val lastBin = (N_PHI - 2) * N_THETA
        colors[botIdx * 3] = color[lastBin * 3]; colors[botIdx * 3 + 1] = color[lastBin * 3 + 1]; colors[botIdx * 3 + 2] = color[lastBin * 3 + 2]

        for (ring in 0 until rings) {
            val pi = ring + 1
            val phi = PI.toFloat() * pi / N_PHI
            val sinPhi = sin(phi)
            val cosPhi = cos(phi)
            for (ti in 0 until N_THETA) {
                val theta = (2f * PI).toFloat() * (ti + 0.5f) / N_THETA
                val id = pi * N_THETA + ti
                val r = radius[id]
                val v = 1 + ring * N_THETA + ti
                positions[v * 3] = cx + r * sinPhi * cos(theta)
                positions[v * 3 + 1] = cy + r * cosPhi
                positions[v * 3 + 2] = cz + r * sinPhi * sin(theta)
                colors[v * 3] = color[id * 3]
                colors[v * 3 + 1] = color[id * 3 + 1]
                colors[v * 3 + 2] = color[id * 3 + 2]
            }
        }

        // Triangles.
        val tris = ArrayList<IntArray>(N_THETA * (rings * 2))
        fun v(ring: Int, ti: Int): Int = 1 + (ring - 1) * N_THETA + (ti % N_THETA)
        for (ti in 0 until N_THETA) {
            tris.add(intArrayOf(0, v(1, ti), v(1, ti + 1)))
        }
        for (ring in 1 until rings) {
            for (ti in 0 until N_THETA) {
                val a = v(ring, ti)
                val b = v(ring, ti + 1)
                val c = v(ring + 1, ti + 1)
                val d = v(ring + 1, ti)
                tris.add(intArrayOf(a, b, c))
                tris.add(intArrayOf(a, c, d))
            }
        }
        for (ti in 0 until N_THETA) {
            tris.add(intArrayOf(botIdx, v(rings, ti + 1), v(rings, ti)))
        }

        // Make the surface face outward: compare normals with the centre direction.
        var outward = 0.0
        for (t in tris) {
            val ax = positions[t[0] * 3] - cx; val ay = positions[t[0] * 3 + 1] - cy; val az = positions[t[0] * 3 + 2] - cz
            val bx = positions[t[1] * 3] - cx; val by = positions[t[1] * 3 + 1] - cy; val bz = positions[t[1] * 3 + 2] - cz
            val gx = positions[t[2] * 3] - cx; val gy = positions[t[2] * 3 + 1] - cy; val gz = positions[t[2] * 3 + 2] - cz
            val e1x = bx - ax; val e1y = by - ay; val e1z = bz - az
            val e2x = gx - ax; val e2y = gy - ay; val e2z = gz - az
            val nx = e1y * e2z - e1z * e2y
            val ny = e1z * e2x - e1x * e2z
            val nz = e1x * e2y - e1y * e2x
            outward += (nx * (ax + bx + gx) + ny * (ay + by + gy) + nz * (az + bz + gz)).toDouble()
        }
        val indices = IntArray(tris.size * 3)
        val flip = outward < 0.0
        for ((k, t) in tris.withIndex()) {
            indices[k * 3] = t[0]
            indices[k * 3 + 1] = if (flip) t[2] else t[1]
            indices[k * 3 + 2] = if (flip) t[1] else t[2]
        }

        // Centre and scale to height 1.0 (Y). The real height in mm is a single multiply.
        val mesh = Mesh(positions, FloatArray(positions.size), indices, name, colors)
        val b = mesh.bounds()
        val centerX = (b[0] + b[3]) / 2f
        val centerY = (b[1] + b[4]) / 2f
        val centerZ = (b[2] + b[5]) / 2f
        val height = (b[4] - b[1]).coerceAtLeast(1e-5f)
        val scale = 1f / height
        for (i in 0 until mesh.vertexCount) {
            mesh.positions[i * 3] = (mesh.positions[i * 3] - centerX) * scale
            mesh.positions[i * 3 + 1] = (mesh.positions[i * 3 + 1] - centerY) * scale
            mesh.positions[i * 3 + 2] = (mesh.positions[i * 3 + 2] - centerZ) * scale
        }
        mesh.computeNormals()
        return mesh
    }
}
