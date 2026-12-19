package com.skydroid.agent.vision

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import com.skydroid.agent.engine.AgentAccessibilityService
import com.skydroid.agent.engine.PrunedTreeSnapshot
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicLong

/**
 * AccessibilityService.takeScreenshot() fallback used when the user declines MediaProjection.
 * Strictly enforces a >= 1150 ms cooldown to respect Android OS screenshot rate limits.
 */
class SilentScreenshotter(
    private val frameBufferPool: FrameBufferPool,
    private val setOfMarkRenderer: SetOfMarkRenderer,
    private val targetWidthPx: Int = 480
) {
    private val lastCaptureTimeMs = AtomicLong(0L)

    suspend fun captureScaledFrame(snapshot: PrunedTreeSnapshot?): RenderedFrame? {
        val service = AgentAccessibilityService.instance ?: return null
        val elapsed = System.currentTimeMillis() - lastCaptureTimeMs.get()
        if (elapsed < MIN_COOLDOWN_MS) {
            delay(MIN_COOLDOWN_MS - elapsed)
        }

        lastCaptureTimeMs.set(System.currentTimeMillis())
        val rawBitmap = service.captureScreenshotBitmap() ?: return null
        val aspect = rawBitmap.height.toFloat() / rawBitmap.width.coerceAtLeast(1).toFloat()
        val outW = targetWidthPx.coerceIn(432, 512)
        val outH = (outW * aspect).toInt().coerceAtLeast(1)

        val scaled = frameBufferPool.acquire(outW, outH)
        return try {
            val canvas = Canvas(scaled)
            canvas.drawBitmap(
                rawBitmap,
                Rect(0, 0, rawBitmap.width, rawBitmap.height),
                Rect(0, 0, outW, outH),
                null
            )
            setOfMarkRenderer.renderAndEncode(scaled, snapshot)
        } finally {
            rawBitmap.recycle()
            frameBufferPool.release(scaled)
        }
    }

    companion object {
        const val MIN_COOLDOWN_MS = 1_150L
    }
}
