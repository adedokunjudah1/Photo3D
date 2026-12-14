package com.photo3d.app.image

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Reads the photo the user picked, whatever app gave it to us.
 *
 * The picked link is copied once into a private cache file, then decoded from that
 * file. Some galleries close the stream after the first read, or hand out a link that
 * only works for a moment; a single copy avoids both problems.
 */
object ImageLoader {

    fun load(context: Context, uri: Uri, maxSide: Int = 1600): Bitmap {
        val file = copyToCache(context, uri)
        return try {
            decode(file, maxSide)
        } finally {
            file.delete()
        }
    }

    /** Square texture used by the model viewer and by the OBJ export. */
    fun texture(bitmap: Bitmap, maxSide: Int = 1024): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= maxSide) return bitmap
        val scale = min(1f, maxSide.toFloat() / longest)
        return Bitmap.createScaledBitmap(
            bitmap,
            max(1, (bitmap.width * scale).toInt()),
            max(1, (bitmap.height * scale).toInt()),
            true,
        )
    }

    private fun copyToCache(context: Context, uri: Uri): File {
        val resolver = context.contentResolver
        val file = File(context.cacheDir, "photo-${System.nanoTime()}.img")
        val attempts = listOf<() -> java.io.InputStream?>(
            { resolver.openInputStream(uri) },
            {
                // Ask for lasting read access, then open the link again.
                runCatching {
                    resolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
                resolver.openInputStream(uri)
            },
            { resolver.openAssetFileDescriptor(uri, "r")?.createInputStream() },
        )

        var lastError: Throwable? = null
        val reasons = mutableListOf<String>()
        for ((index, attempt) in attempts.withIndex()) {
            try {
                val stream = attempt()
                if (stream == null) {
                    reasons += "open ${index + 1}: the app gave no data"
                    continue
                }
                stream.use { input ->
                    file.outputStream().use { output -> input.copyTo(output, 1 shl 16) }
                }
                if (file.length() > 0L) return file
                reasons += "open ${index + 1}: the file was empty (0 bytes)"
            } catch (t: Throwable) {
                lastError = t
                reasons += "open ${index + 1}: ${t.message ?: t.javaClass.simpleName}"
            }
        }

        file.delete()
        throw IllegalStateException(
            buildString {
                append("This app could not read the photo. ")
                append("Pick it again, or tap Browse files.")
                if (reasons.isNotEmpty()) {
                    append("\n\nWhat failed:")
                    reasons.forEach { append("\n• $it") }
                }
            },
            lastError,
        )
    }

    private fun decode(file: File, maxSide: Int): Bitmap {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return decodeModern(file, maxSide)
        }
        return decodeLegacy(file, maxSide)
    }

    /** Android 9 and newer: ImageDecoder turns the photo upright and scales it for us. */
    private fun decodeModern(file: File, maxSide: Int): Bitmap {
        val source = ImageDecoder.createSource(file)
        return try {
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val width = info.size.width
                val height = info.size.height
                if (width < 8 || height < 8) {
                    throw IllegalStateException(
                        "This image is too small to sculpt (${width}×${height} pixels).",
                    )
                }
                val longest = max(width, height)
                if (longest > maxSide) {
                    val scale = maxSide.toFloat() / longest
                    decoder.setTargetSize(
                        max(1, (width * scale).roundToInt()),
                        max(1, (height * scale).roundToInt()),
                    )
                }
            }
        } catch (t: Throwable) {
            if (t is IllegalStateException && t.message?.startsWith("This image is too small") == true) throw t
            throw IllegalStateException(
                "Android could not decode this file as a photo: " +
                    (t.message ?: t.javaClass.simpleName) +
                    ". Use a JPG, PNG or WebP photo.",
                t,
            )
        }
    }

    /** Android 8: decode a scaled copy, then apply the EXIF rotation. */
    private fun decodeLegacy(file: File, maxSide: Int): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth < 8 || bounds.outHeight < 8) {
            throw IllegalStateException(
                "This image is too small to sculpt (${bounds.outWidth}×${bounds.outHeight} pixels).",
            )
        }

        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2

        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, options)
            ?: throw IllegalStateException(
                "Android could not decode this file (${file.length()} bytes). " +
                    "Use a JPG, PNG or WebP photo.",
            )

        val rotation = runCatching {
            when (ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)

        val oriented = if (rotation == 0f) decoded else Bitmap.createBitmap(
            decoded, 0, 0, decoded.width, decoded.height,
            Matrix().apply { postRotate(rotation) }, true,
        ).also { if (it !== decoded) decoded.recycle() }

        val longest = max(oriented.width, oriented.height)
        if (longest <= maxSide) return oriented

        val scale = maxSide.toFloat() / longest
        val scaled = Bitmap.createScaledBitmap(
            oriented,
            max(1, (oriented.width * scale).toInt()),
            max(1, (oriented.height * scale).toInt()),
            true,
        )
        if (scaled !== oriented) oriented.recycle()
        return scaled
    }
}
