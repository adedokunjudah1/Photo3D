package com.photo3d.app.export

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import kotlin.math.max

/**
 * Builds one PNG "carve reference" sheet: orthographic front, side and top views
 * with a grid, so the user can carve the shape from wood or clay.
 */
object Blueprint {

    fun compose(front: Bitmap, side: Bitmap, top: Bitmap, title: String, sizeLine: String): Bitmap {
        val cell = 760
        val gap = 40
        val margin = 60
        val header = 170
        val footer = 80
        val width = margin * 2 + cell * 3 + gap * 2
        val height = header + cell + footer + margin
        val sheet = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(sheet)
        c.drawColor(Color.WHITE)

        val grid = Paint().apply {
            color = Color.rgb(196, 202, 210)
            strokeWidth = 2f
            style = Paint.Style.STROKE
        }
        val border = Paint().apply {
            color = Color.rgb(60, 66, 74)
            strokeWidth = 4f
            style = Paint.Style.STROKE
        }
        val titlePaint = Paint().apply {
            color = Color.rgb(18, 22, 28)
            textSize = 48f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isAntiAlias = true
        }
        val labelPaint = Paint().apply {
            color = Color.rgb(18, 22, 28)
            textSize = 40f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isAntiAlias = true
            textAlign = Paint.Align.CENTER
        }
        val smallPaint = Paint().apply {
            color = Color.rgb(70, 78, 88)
            textSize = 30f
            isAntiAlias = true
        }

        c.drawText("Photo3D - Carve reference", margin.toFloat(), 76f, titlePaint)
        c.drawText("$title   |   $sizeLine   |   Units: millimetres", margin.toFloat(), 126f, smallPaint)

        val views = listOf("FRONT" to front, "SIDE" to side, "TOP" to top)
        val top0 = header.toFloat()
        for ((i, pair) in views.withIndex()) {
            val left = (margin + i * (cell + gap)).toFloat()
            // Cell background and grid.
            c.drawRect(left, top0, left + cell, top0 + cell, Paint().apply { color = Color.WHITE; style = Paint.Style.FILL })
            val step = cell / 10
            for (k in 1 until 10) {
                val x = left + k * step
                val y = top0 + k * step
                c.drawLine(x, top0, x, top0 + cell, grid)
                c.drawLine(left, y, left + cell, y, grid)
            }
            // Centre lines.
            val axis = Paint().apply { color = Color.rgb(150, 160, 175); strokeWidth = 3f }
            c.drawLine(left + cell / 2f, top0, left + cell / 2f, top0 + cell, axis)
            c.drawLine(left, top0 + cell / 2f, left + cell, top0 + cell / 2f, axis)
            // The rendered view, fitted inside the cell.
            val bmp = pair.second
            val scale = minOf(cell * 0.96f / bmp.width, cell * 0.96f / bmp.height)
            val w = bmp.width * scale
            val h = bmp.height * scale
            val dstLeft = left + (cell - w) / 2f
            val dstTop = top0 + (cell - h) / 2f
            c.drawBitmap(
                bmp, null,
                android.graphics.RectF(dstLeft, dstTop, dstLeft + w, dstTop + h),
                Paint(Paint.FILTER_BITMAP_FLAG),
            )
            c.drawRect(left, top0, left + cell, top0 + cell, border)
            c.drawText(pair.first, left + cell / 2f, top0 + cell + 54f, labelPaint)
        }
        val notes = "Grid: 10 x 10. Make the base flat on the print bed. " +
            "Use together with the 3D model for carving from wood or clay."
        c.drawText(notes, margin.toFloat(), height - 30f, smallPaint)
        return sheet
    }

    /** Text summary printed on the sheet header. */
    fun sizeLine(heightMm: Float, widthMm: Float, depthMm: Float): String =
        String.format(
            java.util.Locale.US,
            "Size %.0f x %.0f x %.0f mm (H x W x D) - %.1f cm tall",
            heightMm, max(widthMm, 0f), max(depthMm, 0f), heightMm / 10f,
        )
}
