package com.photo3d.app.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import kotlin.math.max
import kotlin.math.min

/** Decodes JPG, PNG and WebP files, applies EXIF rotation and caps the size. */
object ImageLoader {

    fun load(context: Context, uri: Uri, maxSide: Int = 1600): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        } ?: throw IllegalStateException("Could not open that image.")

        if (bounds.outWidth < 8 || bounds.outHeight < 8) {
            throw IllegalStateException("Image is too small.")
        }

        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2

        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        } ?: throw IllegalStateException("Could not read that image.")

        val rotation = context.contentResolver.openInputStream(uri)?.use { stream ->
            when (ExifInterface(stream).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f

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
}
