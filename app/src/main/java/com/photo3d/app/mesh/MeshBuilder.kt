package com.photo3d.app.mesh

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * A closed, shaded shell built from the photo: a depth-displaced front, a flat back,
 * a rim that closes the edge, and an optional museum base. This is what makes the
 * result read as a solid sculpture instead of a flat picture.
 */
class Mesh(
    val positions: FloatArray,
    val normals: FloatArray,
    val uvs: FloatArray,
    val indices: IntArray,
    /** Triangle counts for the four draw groups, in order. */
    val groups: IntArray,
    val minY: Float,
    val maxY: Float,
    val halfWidth: Float,
) {
    val vertexCount: Int get() = positions.size / 3
    val triangleCount: Int get() = indices.size / 3
    val height: Float get() = maxY - minY
    val centerY: Float get() = (minY + maxY) / 2f

    /** position(3) + normal(3) + uv(2) per vertex, ready for the GPU. */
    fun interleaved(): FloatArray {
        val out = FloatArray(vertexCount * 8)
        var o = 0
        for (i in 0 until vertexCount) {
            out[o++] = positions[i * 3]
            out[o++] = positions[i * 3 + 1]
            out[o++] = positions[i * 3 + 2]
            out[o++] = normals[i * 3]
            out[o++] = normals[i * 3 + 1]
            out[o++] = normals[i * 3 + 2]
            out[o++] = uvs[i * 2]
            out[o++] = uvs[i * 2 + 1]
        }
        return out
    }
}

object MeshBuilder {

    const val PLATE_W = 1f
    private const val DEPTH_SCALE = 0.42f
    private const val BACK_THICKNESS = 0.15f
    private const val GRID_LONG = 220

    fun gridFor(aspect: Float): IntArray =
        if (aspect >= 1f) {
            intArrayOf(GRID_LONG, max(40, (GRID_LONG / aspect).roundToInt()))
        } else {
            intArrayOf(max(40, (GRID_LONG * aspect).roundToInt()), GRID_LONG)
        }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    fun build(depth: DepthMap, strength: Float, pedestal: Boolean): Mesh {
        val aspect = depth.aspect
        val grid = gridFor(aspect)
        val sx = grid[0]
        val sy = grid[1]
        val plateH = PLATE_W / aspect

        val cols = sx + 1
        val rows = sy + 1
        val count = cols * rows

        val positions = FloatArray(count * 2 * 3)
        val uvs = FloatArray(count * 2 * 2)

        for (j in 0 until rows) {
            val ty = j.toFloat() / sy
            val y = (0.5f - ty) * plateH
            for (i in 0 until cols) {
                val tx = i.toFloat() / sx
                val x = (tx - 0.5f) * PLATE_W
                val raw = depth.sample(min(1f, tx), min(1f, ty))
                // Push the far background to a flat plane, so the subject stands out
                // of the relief instead of forming tall walls at the photo edge.
                val shaped = raw * smoothstep(0.04f, 0.22f, raw)
                val d = shaped * strength * DEPTH_SCALE

                val front = (j * cols + i) * 3
                positions[front] = x
                positions[front + 1] = y
                positions[front + 2] = d

                // Flat back: a carved plaque, not a mirrored copy of the photo.
                val back = (count + j * cols + i) * 3
                positions[back] = x
                positions[back + 1] = y
                positions[back + 2] = -BACK_THICKNESS

                val u = (j * cols + i) * 2
                uvs[u] = tx
                uvs[u + 1] = 1f - ty
                val u2 = (count + j * cols + i) * 2
                uvs[u2] = tx
                uvs[u2 + 1] = 1f - ty
            }
        }

        val frontIdx = IntList(sx * sy * 6)
        val backIdx = IntList(sx * sy * 6)
        for (j in 0 until sy) {
            for (i in 0 until sx) {
                val a = j * cols + i
                val b = a + 1
                val c = a + cols
                val d = c + 1
                frontIdx.add(a); frontIdx.add(c); frontIdx.add(b)
                frontIdx.add(b); frontIdx.add(c); frontIdx.add(d)
                backIdx.add(count + a); backIdx.add(count + b); backIdx.add(count + c)
                backIdx.add(count + b); backIdx.add(count + d); backIdx.add(count + c)
            }
        }

        // Rim: stitch the outer boundary so the object is a solid shell.
        val loop = ArrayList<Int>(2 * (cols + rows))
        for (i in 0 until cols) loop.add(i)
        for (j in 1 until rows) loop.add(j * cols + cols - 1)
        for (i in cols - 2 downTo 0) loop.add(sy * cols + i)
        for (j in rows - 2 downTo 1) loop.add(j * cols)

        val rimIdx = IntList(loop.size * 6)
        for (k in loop.indices) {
            val a = loop[k]
            val b = loop[(k + 1) % loop.size]
            rimIdx.add(a); rimIdx.add(b); rimIdx.add(count + b)
            rimIdx.add(a); rimIdx.add(count + b); rimIdx.add(count + a)
        }

        // Base: a two-step museum plinth under the figure.
        val plinthIdx = IntList(72)
        val extraPos = FloatList(48 * 3)
        val extraNrm = FloatList(48 * 3)
        val plateBottom = -plateH / 2f
        if (pedestal) {
            val baseH = (plateH * 0.12f).coerceIn(0.09f, 0.16f)
            val lip = plateH * 0.05f
            val top = plateBottom + lip
            val bottom = top - baseH
            val step = bottom + baseH * 0.42f
            val halfW = PLATE_W * 0.56f
            val halfD = 0.27f

            // Lower step: wider and deeper.
            addBox(extraPos, extraNrm, plinthIdx, extraPos.size / 3,
                halfW, halfD, bottom, step)
            // Upper step: holds the figure.
            addBox(extraPos, extraNrm, plinthIdx, extraPos.size / 3,
                halfW * 0.86f, halfD * 0.82f, step, top)
        }

        val extraVerts = extraPos.size / 3
        val totalVerts = count * 2 + extraVerts
        val pos = FloatArray(totalVerts * 3)
        val nrm = FloatArray(totalVerts * 3)
        val uv = FloatArray(totalVerts * 2)
        System.arraycopy(positions, 0, pos, 0, positions.size)
        System.arraycopy(uvs, 0, uv, 0, uvs.size)
        for (i in 0 until extraVerts * 3) {
            pos[count * 6 + i] = extraPos.data[i]
            nrm[count * 6 + i] = extraNrm.data[i]
        }

        // Smooth normals for the shell, flat normals for the base.
        val indices = IntArray(frontIdx.size + backIdx.size + rimIdx.size + plinthIdx.size)
        var at = 0
        for (i in 0 until frontIdx.size) indices[at++] = frontIdx.data[i]
        for (i in 0 until backIdx.size) indices[at++] = backIdx.data[i]
        for (i in 0 until rimIdx.size) indices[at++] = rimIdx.data[i]
        for (i in 0 until plinthIdx.size) indices[at++] = plinthIdx.data[i]

        accumulateNormals(pos, nrm, indices, frontIdx.size + backIdx.size + rimIdx.size)

        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var halfWidth = 0f
        for (i in 0 until totalVerts) {
            val y = pos[i * 3 + 1]
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            val x = kotlin.math.abs(pos[i * 3])
            if (x > halfWidth) halfWidth = x
        }

        return Mesh(
            positions = pos,
            normals = nrm,
            uvs = uv,
            indices = indices,
            groups = intArrayOf(frontIdx.size / 3, backIdx.size / 3, rimIdx.size / 3, plinthIdx.size / 3),
            minY = minY,
            maxY = maxY,
            halfWidth = halfWidth,
        )
    }

    /** Adds a flat-shaded box between [y0] and [y1]. Each face has its own vertices. */
    private fun addBox(
        positions: FloatList,
        normals: FloatList,
        indices: IntList,
        base: Int,
        halfW: Float,
        halfD: Float,
        y0: Float,
        y1: Float,
    ) {
        var b = base
        fun quad(
            ax: Float, ay: Float, az: Float,
            bx: Float, by: Float, bz: Float,
            cx: Float, cy: Float, cz: Float,
            dx: Float, dy: Float, dz: Float,
            nx: Float, ny: Float, nz: Float,
        ) {
            addQuad(positions, normals, indices, b, ax, ay, az, bx, by, bz, cx, cy, cz, dx, dy, dz, nx, ny, nz)
            b += 4
        }
        val w = halfW
        val h = halfD
        // top
        quad(-w, y1, h, w, y1, h, w, y1, -h, -w, y1, -h, 0f, 1f, 0f)
        // bottom
        quad(-w, y0, -h, w, y0, -h, w, y0, h, -w, y0, h, 0f, -1f, 0f)
        // front (+z)
        quad(-w, y0, h, w, y0, h, w, y1, h, -w, y1, h, 0f, 0f, 1f)
        // back (-z)
        quad(w, y0, -h, -w, y0, -h, -w, y1, -h, w, y1, -h, 0f, 0f, -1f)
        // right (+x)
        quad(w, y0, h, w, y0, -h, w, y1, -h, w, y1, h, 1f, 0f, 0f)
        // left (-x)
        quad(-w, y0, -h, -w, y0, h, -w, y1, h, -w, y1, -h, -1f, 0f, 0f)
    }

    private fun addQuad(
        positions: FloatList,
        normals: FloatList,
        indices: IntList,
        base: Int,
        ax: Float, ay: Float, az: Float,
        bx: Float, by: Float, bz: Float,
        cx: Float, cy: Float, cz: Float,
        dx: Float, dy: Float, dz: Float,
        nx: Float, ny: Float, nz: Float,
    ) {
        positions.add(ax); positions.add(ay); positions.add(az)
        positions.add(bx); positions.add(by); positions.add(bz)
        positions.add(cx); positions.add(cy); positions.add(cz)
        positions.add(dx); positions.add(dy); positions.add(dz)
        repeat(4) {
            normals.add(nx); normals.add(ny); normals.add(nz)
        }
        indices.add(base); indices.add(base + 1); indices.add(base + 2)
        indices.add(base); indices.add(base + 2); indices.add(base + 3)
    }

    private fun accumulateNormals(pos: FloatArray, nrm: FloatArray, indices: IntArray, limit: Int) {
        var i = 0
        while (i < limit) {
            val ia = indices[i]
            val ib = indices[i + 1]
            val ic = indices[i + 2]
            val ax = pos[ia * 3]; val ay = pos[ia * 3 + 1]; val az = pos[ia * 3 + 2]
            val bx = pos[ib * 3]; val by = pos[ib * 3 + 1]; val bz = pos[ib * 3 + 2]
            val cx = pos[ic * 3]; val cy = pos[ic * 3 + 1]; val cz = pos[ic * 3 + 2]
            val e1x = bx - ax; val e1y = by - ay; val e1z = bz - az
            val e2x = cx - ax; val e2y = cy - ay; val e2z = cz - az
            val nx = e1y * e2z - e1z * e2y
            val ny = e1z * e2x - e1x * e2z
            val nz = e1x * e2y - e1y * e2x
            nrm[ia * 3] += nx; nrm[ia * 3 + 1] += ny; nrm[ia * 3 + 2] += nz
            nrm[ib * 3] += nx; nrm[ib * 3 + 1] += ny; nrm[ib * 3 + 2] += nz
            nrm[ic * 3] += nx; nrm[ic * 3 + 1] += ny; nrm[ic * 3 + 2] += nz
            i += 3
        }
        for (k in 0 until limit) {
            val v = indices[k]
            val x = nrm[v * 3]; val y = nrm[v * 3 + 1]; val z = nrm[v * 3 + 2]
            val len = sqrt(x * x + y * y + z * z)
            if (len > 1e-6f) {
                nrm[v * 3] = x / len
                nrm[v * 3 + 1] = y / len
                nrm[v * 3 + 2] = z / len
            } else {
                nrm[v * 3] = 0f
                nrm[v * 3 + 1] = 0f
                nrm[v * 3 + 2] = 1f
            }
        }
    }
}

internal class FloatList(capacity: Int) {
    var data = FloatArray(capacity.coerceAtLeast(16))
    var size = 0

    fun add(v: Float) {
        if (size == data.size) data = data.copyOf(data.size * 2)
        data[size++] = v
    }
}

internal class IntList(capacity: Int) {
    var data = IntArray(capacity.coerceAtLeast(16))
    var size = 0

    fun add(v: Int) {
        if (size == data.size) data = data.copyOf(data.size * 2)
        data[size++] = v
    }
}
