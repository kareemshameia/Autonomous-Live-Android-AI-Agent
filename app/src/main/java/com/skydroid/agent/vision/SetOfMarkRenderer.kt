package com.skydroid.agent.vision

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.skydroid.agent.engine.PrunedTreeSnapshot
import java.io.ByteArrayOutputStream

data class RenderedFrame(
    val jpegBytes: ByteArray,
    val width: Int,
    val height: Int,
    val badgeCount: Int,
    val renderTimeMs: Long
)

/**
 * Draws crisp, high-contrast Set-of-Mark numbered badges [1..N] onto a scaled 432-512 px Bitmap
 * via Canvas (~10 ms) and compresses to 45-50% JPEG (~15-25 KB) strictly in memory.
 * Zero screenshots are ever written to disk.
 */
class SetOfMarkRenderer(
    private val jpegQuality: Int = 48
) {

    private val boxStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f
        color = Color.argb(200, 56, 189, 248) // SkyDroid cyan
    }

    private val badgeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(235, 9, 18, 29) // High-contrast obsidian pill
    }

    private val badgeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f
        color = Color.rgb(56, 189, 248)
    }

    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 13f
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }

    private val outputStream = ByteArrayOutputStream(28 * 1024)
    private val rectF = RectF()
    private val pillRect = RectF()

    @Synchronized
    fun renderAndEncode(
        targetBitmap: Bitmap,
        snapshot: PrunedTreeSnapshot?
    ): RenderedFrame {
        val startMs = System.currentTimeMillis()
        var badgeCount = 0

        if (snapshot != null && snapshot.nodes.isNotEmpty() && snapshot.screenWidth > 0 && snapshot.screenHeight > 0) {
            val canvas = Canvas(targetBitmap)
            val scaleX = targetBitmap.width.toFloat() / snapshot.screenWidth.toFloat()
            val scaleY = targetBitmap.height.toFloat() / snapshot.screenHeight.toFloat()

            snapshot.nodes.values.forEach { node ->
                val left = (node.rect.left * scaleX).coerceIn(0f, targetBitmap.width.toFloat())
                val top = (node.rect.top * scaleY).coerceIn(0f, targetBitmap.height.toFloat())
                val right = (node.rect.right * scaleX).coerceIn(left + 2f, targetBitmap.width.toFloat())
                val bottom = (node.rect.bottom * scaleY).coerceIn(top + 2f, targetBitmap.height.toFloat())

                rectF.set(left, top, right, bottom)
                canvas.drawRoundRect(rectF, 4f, 4f, boxStrokePaint)

                val label = node.id.toString()
                val textWidth = badgeTextPaint.measureText(label)
                val pillW = maxOf(18f, textWidth + 8f)
                val pillH = 16f
                val pillLeft = left.coerceIn(1f, (targetBitmap.width - pillW - 1f).coerceAtLeast(1f))
                val pillTop = top.coerceIn(1f, (targetBitmap.height - pillH - 1f).coerceAtLeast(1f))

                pillRect.set(pillLeft, pillTop, pillLeft + pillW, pillTop + pillH)
                canvas.drawRoundRect(pillRect, 4f, 4f, badgeFillPaint)
                canvas.drawRoundRect(pillRect, 4f, 4f, badgeBorderPaint)

                val textY = pillRect.centerY() - ((badgeTextPaint.descent() + badgeTextPaint.ascent()) / 2f)
                canvas.drawText(label, pillRect.centerX(), textY, badgeTextPaint)
                badgeCount++
            }
        }

        outputStream.reset()
        targetBitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(45, 50), outputStream)
        val bytes = outputStream.toByteArray()
        val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)

        return RenderedFrame(
            jpegBytes = bytes,
            width = targetBitmap.width,
            height = targetBitmap.height,
            badgeCount = badgeCount,
            renderTimeMs = elapsed
        )
    }
}
