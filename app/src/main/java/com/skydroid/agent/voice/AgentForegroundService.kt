package com.skydroid.agent.voice

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.example.BuildConfig
import com.example.R
import com.skydroid.agent.core.AgentSessionController
import com.skydroid.agent.ui.app.MainActivity

/**
 * Foreground service hosting microphone capture and MediaProjection live vision.
 *
 * Strictly enforces Android 14-17 compliance:
 * - Calls startForeground(id, notification, foregroundServiceType) BEFORE calling
 *   MediaProjectionManager.getMediaProjection().
 * - Releases projection and stops foreground cleanly on STOP action or task teardown.
 */
class AgentForegroundService : Service() {

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                AgentSessionController.getInstance(applicationContext).stopSession()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START_WITH_PROJECTION -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }

                // MANDATORY ORDER: startForeground with MEDIA_PROJECTION type FIRST!
                val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                } else {
                    0
                }
                promoteToForeground(fgsType)

                val controller = AgentSessionController.getInstance(applicationContext)
                if (resultCode == Activity.RESULT_OK && data != null) {
                    val mpm = getSystemService(MediaProjectionManager::class.java)
                    val projection = try {
                        mpm.getMediaProjection(resultCode, data)
                    } catch (e: Exception) {
                        if (BuildConfig.DEBUG) {
                            Log.e(TAG, "getMediaProjection failed: ${e.message}")
                        }
                        null
                    }
                    val (w, h, dpi) = resolveDisplaySpecs()
                    controller.startLiveSession(
                        mediaProjection = projection,
                        screenWidth = w,
                        screenHeight = h,
                        densityDpi = dpi
                    )
                } else {
                    controller.startLiveSession(mediaProjection = null)
                }
            }
            ACTION_START_FALLBACK -> {
                val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                } else {
                    0
                }
                promoteToForeground(fgsType)
                AgentSessionController.getInstance(applicationContext)
                    .startLiveSession(mediaProjection = null)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        AgentSessionController.getInstance(applicationContext).stopSession()
        super.onDestroy()
    }

    private fun promoteToForeground(serviceType: Int) {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, serviceType)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun resolveDisplaySpecs(): Triple<Int, Int, Int> {
        val wm = getSystemService(WindowManager::class.java)
        val dpi = resources.displayMetrics.densityDpi.coerceAtLeast(160)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.currentWindowMetrics.bounds
            Triple(b.width().coerceAtLeast(720), b.height().coerceAtLeast(1280), dpi)
        } else {
            @Suppress("DEPRECATION")
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            Triple(dm.widthPixels.coerceAtLeast(720), dm.heightPixels.coerceAtLeast(1280), dpi)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_description)
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, AgentForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(getString(R.string.notification_title_live))
            .setContentText(getString(R.string.notification_text_live))
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_media_pause, getString(R.string.hud_stop), stopIntent)
            .build()
    }

    companion object {
        private const val TAG = "AgentForegroundSvc"
        private const val CHANNEL_ID = "skydroid_live_agent"
        private const val NOTIFICATION_ID = 4101

        const val ACTION_START_WITH_PROJECTION = "com.skydroid.agent.action.START_PROJECTION"
        const val ACTION_START_FALLBACK = "com.skydroid.agent.action.START_FALLBACK"
        const val ACTION_STOP = "com.skydroid.agent.action.STOP"

        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        fun startWithProjection(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, AgentForegroundService::class.java).apply {
                action = ACTION_START_WITH_PROJECTION
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun startFallback(context: Context) {
            val intent = Intent(context, AgentForegroundService::class.java).apply {
                action = ACTION_START_FALLBACK
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, AgentForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
