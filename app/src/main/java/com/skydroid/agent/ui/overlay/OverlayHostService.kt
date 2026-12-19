package com.skydroid.agent.ui.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.R
import com.example.ui.theme.SkyDroidTheme
import com.skydroid.agent.core.AgentSessionController
import kotlin.math.roundToInt

/**
 * Lifecycle-aware WindowManager host rendering:
 * 1. Draggable translucent SkydiveHudBar (SYSTEM_ALERT_WINDOW) — also mitigates Android 14-17 BAL restrictions.
 * 2. Full-screen non-touch-blocking HighlightCanvas flashing 150 ms pre-tap halos.
 */
class OverlayHostService : Service(), LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore get() = store
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private lateinit var windowManager: WindowManager
    private var hudView: ComposeView? = null
    private var hudLayoutParams: WindowManager.LayoutParams? = null
    private var highlightView: ComposeView? = null

    override fun onCreate() {
        super.onCreate()
        savedStateController.performAttach()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        windowManager = getSystemService(WindowManager::class.java)
        createOverlayNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_HIDE -> {
                AgentSessionController.getInstance(applicationContext).setHudVisible(false)
                removeOverlays()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                if (!Settings.canDrawOverlays(this)) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startOverlayForeground()
                lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
                lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
                attachOverlaysIfNeeded()
                AgentSessionController.getInstance(applicationContext).setHudVisible(true)
            }
        }
        return START_STICKY
    }

    private fun startOverlayForeground() {
        val notification = buildOverlayNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(OVERLAY_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(OVERLAY_NOTIFICATION_ID, notification)
        }
    }

    private fun attachOverlaysIfNeeded() {
        val controller = AgentSessionController.getInstance(applicationContext)
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        // 1. Full-screen non-touch-blocking HighlightCanvas
        if (highlightView == null) {
            val canvasParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            )
            val canvasView = ComposeView(this).apply {
                setViewTreeLifecycleOwner(this@OverlayHostService)
                setViewTreeViewModelStoreOwner(this@OverlayHostService)
                setViewTreeSavedStateRegistryOwner(this@OverlayHostService)
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
                setContent {
                    SkyDroidTheme(darkTheme = true) {
                        val target by controller.highlightTarget.collectAsState()
                        HighlightCanvas(target = target)
                    }
                }
            }
            windowManager.addView(canvasView, canvasParams)
            highlightView = canvasView
        }

        // 2. Draggable Skydive HUD Pill Bar
        if (hudView == null) {
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                x = 0
                y = 96
            }
            hudLayoutParams = params

            val pillView = ComposeView(this).apply {
                setViewTreeLifecycleOwner(this@OverlayHostService)
                setViewTreeViewModelStoreOwner(this@OverlayHostService)
                setViewTreeSavedStateRegistryOwner(this@OverlayHostService)
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
                setContent {
                    SkyDroidTheme(darkTheme = true) {
                        val state by controller.uiState.collectAsState()
                        SkydiveHudBar(
                            uiState = state,
                            onDragBy = { dx, dy ->
                                params.x += dx.roundToInt()
                                params.y = (params.y + dy.roundToInt()).coerceAtLeast(24)
                                try {
                                    windowManager.updateViewLayout(this, params)
                                } catch (_: Exception) {
                                }
                            },
                            onToggleInputFocus = { focusable ->
                                params.flags = if (focusable) {
                                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                                } else {
                                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                                }
                                try {
                                    windowManager.updateViewLayout(this, params)
                                } catch (_: Exception) {
                                }
                            },
                            onSendCommand = { cmd -> controller.sendQuickTextCommand(cmd) },
                            onToggleMic = { controller.toggleMicMute() },
                            onStopOrPause = { controller.interruptAndPause("Stopped from HUD") },
                            onConfirmAction = { controller.resolvePendingConfirmation(true) },
                            onCancelAction = { controller.resolvePendingConfirmation(false) },
                            onResumeHandoff = { controller.resumeFromHandoff() },
                            onDismissHud = { hide(applicationContext) }
                        )
                    }
                }
            }
            windowManager.addView(pillView, params)
            hudView = pillView
        }
    }

    private fun removeOverlays() {
        hudView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        hudView = null

        highlightView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        highlightView = null
    }

    override fun onDestroy() {
        removeOverlays()
        AgentSessionController.getInstance(applicationContext).setHudVisible(false)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
        super.onDestroy()
    }

    private fun createOverlayNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                OVERLAY_CHANNEL_ID,
                "SkyDroid HUD Overlay",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    private fun buildOverlayNotification(): Notification =
        NotificationCompat.Builder(this, OVERLAY_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle(getString(R.string.app_name))
            .setContentText("Skydive HUD overlay is active.")
            .setOngoing(true)
            .build()

    companion object {
        private const val OVERLAY_CHANNEL_ID = "skydroid_hud_overlay"
        private const val OVERLAY_NOTIFICATION_ID = 4102
        const val ACTION_SHOW = "com.skydroid.agent.overlay.SHOW"
        const val ACTION_HIDE = "com.skydroid.agent.overlay.HIDE"

        fun show(context: Context) {
            if (!Settings.canDrawOverlays(context)) return
            val intent = Intent(context, OverlayHostService::class.java).setAction(ACTION_SHOW)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun hide(context: Context) {
            val intent = Intent(context, OverlayHostService::class.java).setAction(ACTION_HIDE)
            context.startService(intent)
        }
    }
}
