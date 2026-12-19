package com.skydroid.agent.engine

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.BuildConfig
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

/**
 * Unified AccessibilityService bridging live UI tree inspection, gesture execution,
 * physical user-touch barge-in detection, and Android 11+/14+ takeScreenshot fallback.
 */
class AgentAccessibilityService : AccessibilityService() {

    private val isAgentExecutingGesture = AtomicBoolean(false)
    private val lastAgentActionTimeMs = AtomicLong(0L)

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "AgentAccessibilityService connected")
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg == applicationContext.packageName) return

        when (event.eventType) {
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START -> {
                if (!isWithinAgentActionWindow()) {
                    _userTouchInterrupts.tryEmit(System.currentTimeMillis())
                }
            }
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                if (!isWithinAgentActionWindow()) {
                    _userTouchInterrupts.tryEmit(System.currentTimeMillis())
                }
                _uiTransitions.tryEmit(pkg)
            }
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                _uiTransitions.tryEmit(pkg)
            }
        }
    }

    override fun onInterrupt() {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "AgentAccessibilityService interrupted")
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) {
            instance = null
        }
        _isConnected.value = false
    }

    fun markAgentActionStart() {
        isAgentExecutingGesture.set(true)
        lastAgentActionTimeMs.set(System.currentTimeMillis())
    }

    fun markAgentActionEnd() {
        lastAgentActionTimeMs.set(System.currentTimeMillis())
        isAgentExecutingGesture.set(false)
    }

    private fun isWithinAgentActionWindow(): Boolean {
        if (isAgentExecutingGesture.get()) return true
        return (System.currentTimeMillis() - lastAgentActionTimeMs.get()) < 450L
    }

    fun getScreenMetrics(): Pair<Int, Int> {
        val wm = getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            bounds.width().coerceAtLeast(1) to bounds.height().coerceAtLeast(1)
        } else {
            @Suppress("DEPRECATION")
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels.coerceAtLeast(1) to dm.heightPixels.coerceAtLeast(1)
        }
    }

    /**
     * Captures a fresh PrunedTreeSnapshot without retaining AccessibilityNodeInfo references.
     */
    fun capturePrunedTree(): PrunedTreeSnapshot {
        val (w, h) = getScreenMetrics()
        val root = rootInActiveWindow
        val snapshot = TreePruner.prune(
            root = root,
            screenWidth = w,
            screenHeight = h,
            ignorePackage = null
        )
        _latestSnapshot.value = snapshot
        return snapshot
    }

    /**
     * Detects whether any visible interactive window appears to be a secure window or contains
     * password/OTP inputs. Note: AccessibilityWindowInfo does not expose FLAG_SECURE directly on
     * all OEM builds, so we combine secure window heuristics with TreePruner password/OTP checks.
     */
    fun isSecureScreenLikely(snapshot: PrunedTreeSnapshot): Boolean {
        if (snapshot.hasPasswordField || snapshot.hasOtpIndicators) return true
        val pkgLower = snapshot.packageName.lowercase()
        val sensitivePackages = listOf("wallet", "bank", "authenticator", "keyguard", "password", "1password", "bitwarden")
        return sensitivePackages.any { pkgLower.contains(it) }
    }

    fun findNodeByRectOrId(target: NodeSnapshot): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        return searchNode(root, target, 0)
    }

    private fun searchNode(node: AccessibilityNodeInfo, target: NodeSnapshot, depth: Int): AccessibilityNodeInfo? {
        if (depth > 28) return null
        val rect = android.graphics.Rect()
        node.getBoundsInScreen(rect)
        val centerMatch = kotlin.math.abs(rect.centerX() - target.rect.centerX()) <= 24 &&
            kotlin.math.abs(rect.centerY() - target.rect.centerY()) <= 24
        val idMatch = target.viewId.isNotBlank() && node.viewIdResourceName == target.viewId
        if (centerMatch && (idMatch || node.isClickable == target.isClickable || node.isEditable == target.isEditable)) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val match = searchNode(child, target, depth + 1)
            if (match != null) return match
        }
        return null
    }

    suspend fun dispatchTapGesture(x: Float, y: Float, durationMs: Long = 65L): Boolean {
        markAgentActionStart()
        return try {
            val path = Path().apply { moveTo(x, y) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            suspendCancellableCoroutine { cont ->
                val accepted = dispatchGesture(
                    gesture,
                    object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(false)
                        }
                    },
                    null
                )
                if (!accepted && cont.isActive) {
                    cont.resume(false)
                }
            }
        } finally {
            markAgentActionEnd()
        }
    }

    suspend fun dispatchSwipeGesture(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long = 320L
    ): Boolean {
        markAgentActionStart()
        return try {
            val path = Path().apply {
                moveTo(x1, y1)
                lineTo(x2, y2)
            }
            val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            suspendCancellableCoroutine { cont ->
                val accepted = dispatchGesture(
                    gesture,
                    object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(false)
                        }
                    },
                    null
                )
                if (!accepted && cont.isActive) {
                    cont.resume(false)
                }
            }
        } finally {
            markAgentActionEnd()
        }
    }

    suspend fun captureScreenshotBitmap(): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return suspendCancellableCoroutine { cont ->
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val hwBuffer = screenshot.hardwareBuffer
                        val colorSpace = screenshot.colorSpace
                        val bitmap = try {
                            Bitmap.wrapHardwareBuffer(hwBuffer, colorSpace)
                                ?.copy(Bitmap.Config.ARGB_8888, true)
                        } catch (_: Exception) {
                            null
                        } finally {
                            hwBuffer.close()
                        }
                        if (cont.isActive) cont.resume(bitmap)
                    }

                    override fun onFailure(errorCode: Int) {
                        if (BuildConfig.DEBUG) {
                            Log.w(TAG, "takeScreenshot failed with errorCode=$errorCode")
                        }
                        if (cont.isActive) cont.resume(null)
                    }
                }
            )
        }
    }

    companion object {
        private const val TAG = "AgentAccessibilitySvc"

        @Volatile
        var instance: AgentAccessibilityService? = null
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _latestSnapshot = MutableStateFlow<PrunedTreeSnapshot?>(null)
        val latestSnapshot: StateFlow<PrunedTreeSnapshot?> = _latestSnapshot.asStateFlow()

        private val _uiTransitions = MutableSharedFlow<String>(extraBufferCapacity = 32)
        val uiTransitions: SharedFlow<String> = _uiTransitions.asSharedFlow()

        private val _userTouchInterrupts = MutableSharedFlow<Long>(extraBufferCapacity = 16)
        val userTouchInterrupts: SharedFlow<Long> = _userTouchInterrupts.asSharedFlow()
    }
}
