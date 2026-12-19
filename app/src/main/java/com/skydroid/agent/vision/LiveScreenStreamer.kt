package com.skydroid.agent.vision

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import com.example.BuildConfig
import com.skydroid.agent.engine.AgentAccessibilityService
import com.skydroid.agent.engine.PrunedTreeSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class VisionTelemetry(
    val isStreaming: Boolean = false,
    val isPausedForPrivacy: Boolean = false,
    val currentFps: Float = 0f,
    val lastFrameKb: Int = 0,
    val lastRenderMs: Long = 0L,
    val lastBadgeCount: Int = 0,
    val usingFallbackScreenshotter: Boolean = false,
    val frameCount: Long = 0L
)

/**
 * Hardware-downscaled 432-512 px MediaProjection -> ImageReader vision pipeline with adaptive
 * 1-2 FPS rate control, FrameBufferPool reuse, Set-of-Mark rendering, and SilentScreenshotter fallback.
 *
 * Strictly obeys Android 14-17 compliance:
 * - Registers MediaProjection.Callback BEFORE calling createVirtualDisplay().
 * - Always closes every Image inside try { ... } finally { image.close() }.
 * - Never writes any frame to disk.
 * - Immediately pauses capture when a secure/password screen is active or idle > 45s.
 */
class LiveScreenStreamer(
    private val targetWidthPx: Int = 480
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val frameBufferPool = FrameBufferPool(maxPoolSize = 3)
    private val renderer = SetOfMarkRenderer(jpegQuality = 48)
    private val silentFallback = SilentScreenshotter(frameBufferPool, renderer, targetWidthPx)

    private var handlerThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var streamJob: Job? = null
    private var transitionCollectorJob: Job? = null

    private val isPausedForPrivacy = AtomicBoolean(false)
    private val isStreaming = AtomicBoolean(false)
    private val burstUntilMs = AtomicLong(0L)
    private val lastTaskActivityMs = AtomicLong(System.currentTimeMillis())
    private val frameCounter = AtomicLong(0L)

    private val _telemetry = MutableStateFlow(VisionTelemetry())
    val telemetry: StateFlow<VisionTelemetry> = _telemetry.asStateFlow()

    fun notifyTaskActivity() {
        lastTaskActivityMs.set(System.currentTimeMillis())
    }

    fun triggerBurst() {
        burstUntilMs.set(System.currentTimeMillis() + BURST_DURATION_MS)
    }

    fun setPrivacyPaused(paused: Boolean) {
        isPausedForPrivacy.set(paused)
        _telemetry.value = _telemetry.value.copy(
            isPausedForPrivacy = paused,
            currentFps = if (paused) 0f else _telemetry.value.currentFps
        )
    }

    fun startWithMediaProjection(
        projection: MediaProjection,
        screenWidth: Int,
        screenHeight: Int,
        densityDpi: Int,
        onFrame: (RenderedFrame, Long, PrunedTreeSnapshot?) -> Unit,
        onProjectionStopped: () -> Unit
    ) {
        stop()

        val scaledW = targetWidthPx.coerceIn(432, 512)
        val aspect = screenHeight.toFloat() / screenWidth.coerceAtLeast(1).toFloat()
        val scaledH = (scaledW * aspect).toInt().coerceAtLeast(1).let { if (it % 2 == 0) it else it + 1 }

        val thread = HandlerThread("SkyDroidVisionThread").apply { start() }
        val handler = Handler(thread.looper)
        handlerThread = thread
        captureHandler = handler
        mediaProjection = projection

        // Android 14-17 MANDATORY: register callback BEFORE createVirtualDisplay().
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "MediaProjection stopped by OS/user")
                }
                stop()
                onProjectionStopped()
            }
        }, handler)

        val reader = ImageReader.newInstance(scaledW, scaledH, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        virtualDisplay = projection.createVirtualDisplay(
            "SkyDroidLiveVision",
            scaledW,
            scaledH,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        )

        isStreaming.set(true)
        notifyTaskActivity()
        _telemetry.value = VisionTelemetry(
            isStreaming = true,
            isPausedForPrivacy = isPausedForPrivacy.get(),
            currentFps = 1.0f,
            usingFallbackScreenshotter = false
        )

        observeUiTransitions()

        streamJob = scope.launch {
            while (isActive && isStreaming.get()) {
                val now = System.currentTimeMillis()
                val intervalMs = if (now < burstUntilMs.get()) BURST_INTERVAL_MS else BASELINE_INTERVAL_MS
                val targetFps = if (intervalMs == BURST_INTERVAL_MS) 2.0f else 1.0f

                val idlePaused = (now - lastTaskActivityMs.get()) > IDLE_PAUSE_MS
                val snapshot = AgentAccessibilityService.instance?.capturePrunedTree()
                val secureDetected = snapshot != null &&
                    AgentAccessibilityService.instance?.isSecureScreenLikely(snapshot) == true

                if (isPausedForPrivacy.get() || secureDetected || idlePaused) {
                    if (secureDetected) {
                        _telemetry.value = _telemetry.value.copy(
                            isPausedForPrivacy = true,
                            currentFps = 0f
                        )
                    }
                    delay(500L)
                    continue
                }

                val frame = acquireAndRenderMediaProjectionFrame(reader, scaledW, scaledH, snapshot)
                if (frame != null) {
                    val fid = frameCounter.incrementAndGet()
                    _telemetry.value = VisionTelemetry(
                        isStreaming = true,
                        isPausedForPrivacy = false,
                        currentFps = targetFps,
                        lastFrameKb = (frame.jpegBytes.size / 1024).coerceAtLeast(1),
                        lastRenderMs = frame.renderTimeMs,
                        lastBadgeCount = frame.badgeCount,
                        usingFallbackScreenshotter = false,
                        frameCount = fid
                    )
                    onFrame(frame, fid, snapshot)
                }

                delay(intervalMs)
            }
        }
    }

    /**
     * Starts silent Accessibility takeScreenshot() fallback when MediaProjection is declined.
     */
    fun startWithAccessibilityFallback(
        onFrame: (RenderedFrame, Long, PrunedTreeSnapshot?) -> Unit
    ) {
        stop()
        isStreaming.set(true)
        notifyTaskActivity()
        _telemetry.value = VisionTelemetry(
            isStreaming = true,
            isPausedForPrivacy = isPausedForPrivacy.get(),
            currentFps = 0.85f,
            usingFallbackScreenshotter = true
        )

        streamJob = scope.launch {
            while (isActive && isStreaming.get()) {
                val now = System.currentTimeMillis()
                val idlePaused = (now - lastTaskActivityMs.get()) > IDLE_PAUSE_MS
                val snapshot = AgentAccessibilityService.instance?.capturePrunedTree()
                val secureDetected = snapshot != null &&
                    AgentAccessibilityService.instance?.isSecureScreenLikely(snapshot) == true

                if (isPausedForPrivacy.get() || secureDetected || idlePaused) {
                    delay(500L)
                    continue
                }

                val frame = silentFallback.captureScaledFrame(snapshot)
                if (frame != null) {
                    val fid = frameCounter.incrementAndGet()
                    _telemetry.value = VisionTelemetry(
                        isStreaming = true,
                        isPausedForPrivacy = false,
                        currentFps = 0.85f,
                        lastFrameKb = (frame.jpegBytes.size / 1024).coerceAtLeast(1),
                        lastRenderMs = frame.renderTimeMs,
                        lastBadgeCount = frame.badgeCount,
                        usingFallbackScreenshotter = true,
                        frameCount = fid
                    )
                    onFrame(frame, fid, snapshot)
                } else {
                    delay(SilentScreenshotter.MIN_COOLDOWN_MS)
                }
            }
        }
    }

    private fun acquireAndRenderMediaProjectionFrame(
        reader: ImageReader,
        width: Int,
        height: Int,
        snapshot: PrunedTreeSnapshot?
    ): RenderedFrame? {
        val image: Image = try {
            reader.acquireLatestImage()
        } catch (_: Exception) {
            null
        } ?: return null

        var pooledBitmap: Bitmap? = null
        var paddedBitmap: Bitmap? = null
        return try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * width
            val strideWidth = width + rowPadding / pixelStride.coerceAtLeast(1)

            if (strideWidth == width) {
                pooledBitmap = frameBufferPool.acquire(width, height)
                pooledBitmap.copyPixelsFromBuffer(buffer)
                renderer.renderAndEncode(pooledBitmap, snapshot)
            } else {
                paddedBitmap = frameBufferPool.acquire(strideWidth, height)
                paddedBitmap.copyPixelsFromBuffer(buffer)
                pooledBitmap = frameBufferPool.acquire(width, height)
                val canvas = android.graphics.Canvas(pooledBitmap)
                canvas.drawBitmap(
                    paddedBitmap,
                    android.graphics.Rect(0, 0, width, height),
                    android.graphics.Rect(0, 0, width, height),
                    null
                )
                renderer.renderAndEncode(pooledBitmap, snapshot)
            }
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) {
                Log.w(TAG, "Frame capture error: ${e.message}")
            }
            null
        } finally {
            // MANDATORY: always close Image to avoid exhausting ImageReader maxImages=2.
            image.close()
            frameBufferPool.release(paddedBitmap)
            frameBufferPool.release(pooledBitmap)
        }
    }

    private fun observeUiTransitions() {
        transitionCollectorJob?.cancel()
        transitionCollectorJob = scope.launch {
            AgentAccessibilityService.uiTransitions.collect {
                triggerBurst()
            }
        }
    }

    fun stop() {
        isStreaming.set(false)
        streamJob?.cancel()
        streamJob = null
        transitionCollectorJob?.cancel()
        transitionCollectorJob = null

        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        virtualDisplay = null

        try {
            imageReader?.close()
        } catch (_: Exception) {
        }
        imageReader = null

        try {
            mediaProjection?.stop()
        } catch (_: Exception) {
        }
        mediaProjection = null

        handlerThread?.quitSafely()
        handlerThread = null
        captureHandler = null

        frameBufferPool.clear()
        _telemetry.value = VisionTelemetry(isStreaming = false)
    }

    companion object {
        private const val TAG = "LiveScreenStreamer"
        private const val BASELINE_INTERVAL_MS = 1_000L // 1 FPS baseline
        private const val BURST_INTERVAL_MS = 500L     // 2 FPS burst on UI transitions
        private const val BURST_DURATION_MS = 3_000L
        private const val IDLE_PAUSE_MS = 45_000L      // Pause frames after 45s idle
    }
}
