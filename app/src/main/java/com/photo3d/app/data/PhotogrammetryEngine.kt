package com.photo3d.app.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.photo3d.app.mesh.Mesh
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.calib3d.Calib3d
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.DMatch
import org.opencv.core.KeyPoint
import org.opencv.core.Mat
import org.opencv.core.MatOfDMatch
import org.opencv.core.MatOfKeyPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.features2d.BFMatcher
import org.opencv.features2d.ORB
import org.opencv.imgproc.Imgproc
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Thrown when a scan cannot be built. The message is shown to the user as-is
 * and says exactly what to fix (number of matched photos, overlap, light).
 */
class ScanException(message: String) : Exception(message)

data class ScanProgress(val step: Int, val title: String, val detail: String, val fraction: Float)

data class ScanReport(
    val usedPhotos: Int,
    val matchedPhotos: Int,
    val inlierMatches: Int,
    val points: Int,
)

/**
 * On-device photogrammetry. Pure math on the phone with OpenCV (no AI model, no server).
 *
 *  1. ORB features per photo
 *  2. Match neighbours + RANSAC fundamental matrix
 *  3. Relative pose from the essential matrix, triangulate a sparse cloud
 *  4. Fit a closed surface (radial mesh) around the cloud
 *  5. Colour every vertex from the photos
 *
 * The result is a closed mesh with vertex colours. Its height is exactly 1.0
 * unit, so the real height in mm is a single multiply later.
 */
class PhotogrammetryEngine(
    private val maxSide: Int = 860,
    private val maxFeatures: Int = 1800,
) {

    fun process(files: List<File>, progress: (ScanProgress) -> Unit): Pair<Mesh, ScanReport> {
        ensureOpenCv()
        val n = files.size
        if (n < 1) {
            throw ScanException("No photos available - add at least 2 photos from different angles.")
        }
        if (n == 1) {
            throw ScanException("Only 1 photo available - need at least 2 photos from different angles.")
        }

        // ---------------------------------------------------------- 1. features
        val orb = ORB.create(maxFeatures, 1.2f, 8, 31, 0, 2, ORB.HARRIS_SCORE, 31, 20)
        val keypoints = ArrayList<Array<KeyPoint>>(n)
        val descriptors = ArrayList<Mat>(n)
        val thumbs = ArrayList<IntArray>(n)
        val thumbW = 48
        val thumbH = 36
        var imageW = 0
        var imageH = 0

        for ((index, file) in files.withIndex()) {
            progress(ScanProgress(1, "Finding points ${index + 1}/$n...", "Detecting corners on photo ${index + 1}", index / (n * 3f)))
            val bmp = CameraMath.loadBitmap(file, maxSide) ?: throw ScanException("Photo ${index + 1} could not be read. Retake that photo.")
            if (index == 0) {
                imageW = bmp.width
                imageH = bmp.height
            }
            val rgba = Mat()
            Utils.bitmapToMat(bmp, rgba)
            val gray = Mat()
            Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
            val kp = MatOfKeyPoint()
            val desc = Mat()
            orb.detectAndCompute(gray, Mat(), kp, desc)
            val kpArray = kp.toArray()
            if (kpArray.size < 20 || desc.empty()) {
                gray.release(); rgba.release(); bmp.recycle()
                throw ScanException("Photo ${index + 1} has too little detail - move a little closer and retake.")
            }
            keypoints.add(kpArray)
            descriptors.add(desc)
            gray.release()
            rgba.release()

            val small = Bitmap.createScaledBitmap(bmp, thumbW, thumbH, true)
            val pixels = IntArray(thumbW * thumbH)
            small.getPixels(pixels, 0, thumbW, 0, 0, thumbW, thumbH)
            if (small !== bmp) small.recycle()
            thumbs.add(pixels)
            bmp.recycle()
        }

        // ---------------------------------------------------------- 2. matching
        progress(ScanProgress(2, "Matching photos...", "Comparing $n photos with their neighbours", 0.35f))
        val matcher = BFMatcher.create(Core.NORM_HAMMING, false)
        val links = arrayOfNulls<Link>(n)
        val matchedPhotos = HashSet<Int>()
        var inlierTotal = 0
        for (i in 0 until n) {
            for (j in listOf((i + 1) % n, (i + 2) % n)) {
                if (i == j) continue
                if (j == 0) continue // loop closure check only counts for matching below
                val good = CameraMath.matchGood(matcher, descriptors[i], descriptors[j])
                if (good.size < 20) continue
                val ptsA = DoubleArray(good.size * 2)
                val ptsB = DoubleArray(good.size * 2)
                for ((k, m) in good.withIndex()) {
                    val a = keypoints[i][m.queryIdx].pt
                    val b = keypoints[j][m.trainIdx].pt
                    ptsA[k * 2] = a.x; ptsA[k * 2 + 1] = a.y
                    ptsB[k * 2] = b.x; ptsB[k * 2 + 1] = b.y
                }
                val matA = CameraMath.pointsMat(ptsA)
                val matB = CameraMath.pointsMat(ptsB)
                val mask = Mat()
                val f = Calib3d.findFundamentalMat(matA, matB, Calib3d.FM_RANSAC, 2.0, 0.999, mask)
                val inliers = if (!mask.empty()) Core.countNonZero(mask) else 0
                if (!f.empty() && f.rows() >= 3 && inliers >= 25) {
                    inlierTotal += inliers
                    matchedPhotos.add(i)
                    matchedPhotos.add(j)
                    if (j == i + 1) {
                        links[i] = Link(f, good, ptsA, ptsB, inliers)
                    }
                }
                f.release(); mask.release(); matA.release(); matB.release()
            }
            progress(ScanProgress(2, "Matching photos...", "Photo ${i + 1} of $n", 0.35f + 0.15f * (i + 1) / n))
        }

        // Check the wrap-around pair (last photo to first photo) too.
        run {
            val i = n - 1
            val good = CameraMath.matchGood(matcher, descriptors[i], descriptors[0])
            if (good.size >= 20) {
                val ptsA = DoubleArray(good.size * 2)
                val ptsB = DoubleArray(good.size * 2)
                for ((k, m) in good.withIndex()) {
                    val a = keypoints[i][m.queryIdx].pt
                    val b = keypoints[0][m.trainIdx].pt
                    ptsA[k * 2] = a.x; ptsA[k * 2 + 1] = a.y
                    ptsB[k * 2] = b.x; ptsB[k * 2 + 1] = b.y
                }
                val matA = CameraMath.pointsMat(ptsA)
                val matB = CameraMath.pointsMat(ptsB)
                val mask = Mat()
                val f = Calib3d.findFundamentalMat(matA, matB, Calib3d.FM_RANSAC, 2.0, 0.999, mask)
                if (!f.empty() && f.rows() >= 3 && !mask.empty() && Core.countNonZero(mask) >= 25) {
                    inlierTotal += Core.countNonZero(mask)
                    matchedPhotos.add(i)
                    matchedPhotos.add(0)
                }
                f.release(); mask.release(); matA.release(); matB.release()
            }
        }

        val need = if (n < 6) max(2, n - 1) else max(6, (n * 0.4f).toInt())
        if (matchedPhotos.size < need) {
            throw ScanException(
                "Only ${matchedPhotos.size} photos matched - need more overlap, retake from 90° and 270°"
            )
        }

        // ---------------------------------------------------------- 3. sparse cloud
        progress(ScanProgress(3, "Building point cloud...", "Triangulating matched points", 0.52f))
        val w = max(1, imageW)
        val h = max(1, imageH)
        val focal = 0.9 * w
        val cx = w / 2.0
        val cy = h / 2.0
        val kMat = DoubleArray(9)
        kMat[0] = focal; kMat[2] = cx
        kMat[4] = focal; kMat[5] = cy
        kMat[8] = 1.0
        val p1 = CameraMath.projectionIdentity(kMat)

        var rCur = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)
        var tCur = doubleArrayOf(0.0, 0.0, 0.0)

        val pointList = ArrayList<FloatArray>(4096) // x, y, z, r, g, b
        val maxPoints = 6000

        for (i in 0 until n - 1) {
            val link = links[i]
            if (link == null) {
                progress(ScanProgress(3, "Building point cloud...", "Photo ${i + 1} skipped (weak match)", 0.52f + 0.28f * i / (n - 1)))
                continue
            }
            // E = K^T * F * K
            val f3 = CameraMath.matTo3x3(link.f)
            val e = CameraMath.mul3(CameraMath.transpose3(kMat), CameraMath.mul3(f3, kMat))
            val r1 = Mat(3, 3, CvType.CV_64F)
            val r2 = Mat(3, 3, CvType.CV_64F)
            val tMat = Mat(3, 1, CvType.CV_64F)
            Calib3d.decomposeEssentialMat(CameraMath.doubleArrayToMat(e), r1, r2, tMat)
            val r1d = CameraMath.matTo3x3(r1)
            val r2d = CameraMath.matTo3x3(r2)
            val td = DoubleArray(3)
            tMat.get(0, 0, td)
            r1.release(); r2.release(); tMat.release()

            val candidates = listOf(
                r1d to td,
                r1d to doubleArrayOf(-td[0], -td[1], -td[2]),
                r2d to td,
                r2d to doubleArrayOf(-td[0], -td[1], -td[2]),
            )
            var bestR = candidates[0].first
            var bestT = candidates[0].second
            var bestCount = -1
            val sampleCount = min(link.good.size, 60)
            for ((rRel, tRel) in candidates) {
                val p2 = CameraMath.projectionFromPose(kMat, rRel, tRel)
                var good = 0
                for (m in 0 until sampleCount) {
                    val dm = link.good[m]
                    val a = keypoints[i][dm.queryIdx].pt
                    val b = keypoints[i + 1][dm.trainIdx].pt
                    val x = CameraMath.triangulate(p1, p2, a.x, a.y, b.x, b.y) ?: continue
                    val depth1 = x[2]
                    val depth2 = rRel[6] * x[0] + rRel[7] * x[1] + rRel[8] * x[2] + tRel[2]
                    if (depth1 > 0.1 && depth2 > 0.1) good++
                }
                if (good > bestCount) {
                    bestCount = good; bestR = rRel; bestT = tRel
                }
            }
            if (bestCount < 8) continue

            val p2 = CameraMath.projectionFromPose(kMat, bestR, bestT)
            var added = 0
            for (dm in link.good) {
                if (pointList.size >= maxPoints) break
                val a = keypoints[i][dm.queryIdx].pt
                val b = keypoints[i + 1][dm.trainIdx].pt
                val x = CameraMath.triangulate(p1, p2, a.x, a.y, b.x, b.y) ?: continue
                val depth1 = x[2]
                val depth2 = bestR[6] * x[0] + bestR[7] * x[1] + bestR[8] * x[2] + bestT[2]
                if (depth1 <= 0.1 || depth2 <= 0.1 || depth1 > 12.0) continue
                val bx = rCur[0] * x[0] + rCur[1] * x[1] + rCur[2] * x[2] + tCur[0]
                val by = rCur[3] * x[0] + rCur[4] * x[1] + rCur[5] * x[2] + tCur[1]
                val bz = rCur[6] * x[0] + rCur[7] * x[1] + rCur[8] * x[2] + tCur[2]
                if (bx * bx + by * by + bz * bz > 144.0) continue
                val col = CameraMath.sampleColor(thumbs[i], thumbW, thumbH, (a.x / w).toFloat(), (a.y / h).toFloat())
                pointList.add(floatArrayOf(bx.toFloat(), by.toFloat(), bz.toFloat(), col[0], col[1], col[2]))
                added++
            }

            // Advance the camera pose: X_base = Rcur * (Rrel * X + trel) + tcur.
            val newR = CameraMath.mul3(rCur, bestR)
            val rt = CameraMath.mulVec3(rCur, bestT)
            rCur = newR
            tCur = doubleArrayOf(rt[0] + tCur[0], rt[1] + tCur[1], rt[2] + tCur[2])

            progress(ScanProgress(3, "Building point cloud...", "Photo ${i + 1} of ${n - 1} - ${pointList.size} points", 0.52f + 0.28f * (i + 1) / (n - 1)))
        }

        if (pointList.size < 40) {
            throw ScanException(
                "Only ${pointList.size} 3D points built - need more overlap, retake with slow 9° steps"
            )
        }

        // ---------------------------------------------------------- 4 + 5. mesh + colour
        progress(ScanProgress(4, "Building mesh...", "Fitting a closed surface to ${pointList.size} points", 0.84f))
        val points = FloatArray(pointList.size * 3)
        val colors = FloatArray(pointList.size * 3)
        for ((idx, p) in pointList.withIndex()) {
            points[idx * 3] = p[0]; points[idx * 3 + 1] = p[1]; points[idx * 3 + 2] = p[2]
            colors[idx * 3] = p[3]; colors[idx * 3 + 1] = p[4]; colors[idx * 3 + 2] = p[5]
        }
        progress(ScanProgress(5, "Adding color...", "Smoothing and colouring vertices", 0.94f))
        val mesh = RadialMesher.build(points, colors, "scan")

        progress(ScanProgress(5, "Done", "Model built from ${matchedPhotos.size} photos", 1f))
        val report = ScanReport(
            usedPhotos = n,
            matchedPhotos = matchedPhotos.size,
            inlierMatches = inlierTotal,
            points = pointList.size,
        )
        return mesh to report
    }

    data class Link(
        val f: Mat,
        val good: List<DMatch>,
        val ptsA: DoubleArray,
        val ptsB: DoubleArray,
        val inliers: Int,
    )

    companion object {
        @Volatile
        private var openCvReady = false

        fun ensureOpenCv() {
            if (openCvReady) return
            synchronized(this) {
                if (openCvReady) return
                val ok = try {
                    OpenCVLoader.initLocal()
                } catch (_: Throwable) {
                    false
                }
                if (!ok) {
                    throw ScanException("OpenCV could not start on this phone. Restart the app and try again.")
                }
                openCvReady = true
            }
        }
    }
}
