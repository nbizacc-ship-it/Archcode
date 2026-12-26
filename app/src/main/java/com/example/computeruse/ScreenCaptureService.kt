package com.example.computeruse

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.example.R

class ScreenCaptureService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            cleanupSession()
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            cleanupSession()
            stopSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            ScreenCaptureManager.onCaptureError("MediaProjection consent not granted.")
            stopSelf()
            return START_NOT_STICKY
        }

        startForegroundSafely()

        val projMgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        val projection = runCatching { projMgr?.getMediaProjection(resultCode, resultData) }.getOrElse { err ->
            ScreenCaptureManager.onCaptureError("MediaProjection denied (${err.javaClass.simpleName}): ${err.message.orEmpty()}")
            stopSelf()
            return START_NOT_STICKY
        }
        if (projection == null) {
            ScreenCaptureManager.onCaptureError("Failed to obtain MediaProjection session.")
            stopSelf()
            return START_NOT_STICKY
        }

        cleanupSession()
        mediaProjection = projection
        val createdOk = runCatching {
            projection.registerCallback(projectionCallback, mainHandler)
            val (width, height, density) = computeCaptureDimensions()
            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            imageReader = reader
            virtualDisplay = projection.createVirtualDisplay(
                "ArchCodeScreenCapture",
                width,
                height,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                mainHandler
            )
            ScreenCaptureManager.attachSession(reader, projection)
        }.onFailure { err ->
            cleanupSession()
            ScreenCaptureManager.onCaptureError("Screen capture start failed (${err.javaClass.simpleName}): ${err.message.orEmpty()}")
            stopSelf()
        }.isSuccess
        if (!createdOk) return START_NOT_STICKY
        return START_NOT_STICKY
    }

    private fun computeCaptureDimensions(): Triple<Int, Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        val dm = DisplayMetrics()
        val rawW: Int
        val rawH: Int
        val density: Int
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
            val bounds = wm.currentWindowMetrics.bounds
            rawW = bounds.width().coerceAtLeast(1)
            rawH = bounds.height().coerceAtLeast(1)
            density = resources.displayMetrics.densityDpi.coerceAtLeast(160)
        } else if (wm != null) {
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            rawW = dm.widthPixels.coerceAtLeast(1)
            rawH = dm.heightPixels.coerceAtLeast(1)
            density = dm.densityDpi.coerceAtLeast(160)
        } else {
            rawW = resources.displayMetrics.widthPixels.coerceAtLeast(1)
            rawH = resources.displayMetrics.heightPixels.coerceAtLeast(1)
            density = resources.displayMetrics.densityDpi.coerceAtLeast(160)
        }
        val (w, h) = computeScaledDimensions(rawW, rawH, maxDimension = 1080)
        return Triple(w, h, density)
    }

    private fun startForegroundSafely() {
        createNotificationChannel()
        val notif = buildNotification()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
            } else {
                startForeground(NOTIFICATION_ID, notif)
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.screen_capture_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.screen_capture_channel_desc)
            }
            mgr.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("ArchCode Screen Vision Active")
            .setContentText("Authorized MediaProjection session running for agent inspection.")
            .setOngoing(true)
            .build()
    }

    private fun cleanupSession() {
        ScreenCaptureManager.detachSession()
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching {
            mediaProjection?.unregisterCallback(projectionCallback)
            mediaProjection?.stop()
        }
        mediaProjection = null
    }

    override fun onDestroy() {
        cleanupSession()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "archcode_screen_capture"
        private const val NOTIFICATION_ID = 8083
        const val ACTION_START = "com.example.computeruse.ACTION_START_CAPTURE"
        const val ACTION_STOP = "com.example.computeruse.ACTION_STOP_CAPTURE"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        fun startWithConsent(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, ScreenCaptureService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        internal fun computeScaledDimensions(
            rawWidth: Int,
            rawHeight: Int,
            maxDimension: Int = 1080
        ): Pair<Int, Int> {
            val safeW = rawWidth.coerceAtLeast(1)
            val safeH = rawHeight.coerceAtLeast(1)
            val maxSide = maxOf(safeW, safeH)
            val cap = maxDimension.coerceAtLeast(1)
            val scale = if (maxSide > cap) cap.toFloat() / maxSide.toFloat() else 1f
            val w = (safeW * scale).toInt().coerceAtLeast(1)
            val h = (safeH * scale).toInt().coerceAtLeast(1)
            return w to h
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ScreenCaptureService::class.java))
        }
    }
}
