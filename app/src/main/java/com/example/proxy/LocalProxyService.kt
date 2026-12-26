package com.example.proxy

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.data.network.RepoProviderSyncService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class LocalProxyService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var server: LocalHttpProxyServer? = null
    private var bootJob: Job? = null
    @Volatile private var stopRequested: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopProxy()
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                val port = intent?.getIntExtra(EXTRA_PORT, 8082) ?: 8082
                startForegroundWithNotification(port)
                bootProxy(port)
            }
        }
        return START_STICKY
    }

    private fun startForegroundWithNotification(port: Int) {
        ensureNotificationChannel()
        val notification = buildNotification(port)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }
    }

    private fun bootProxy(port: Int) {
        stopRequested = false
        bootJob?.cancel()
        bootJob = scope.launch {
            if (stopRequested || !isActive) return@launch
            if (ProxyRuntimeManager.isPortListening(port, 160)) {
                ProxyRuntimeManager.setStatus(status = ProxyStatus.RUNNING, port = port)
            } else {
                server?.stop()
                val instance = LocalHttpProxyServer(applicationContext, port)
                if (stopRequested || !isActive) {
                    instance.destroy()
                    return@launch
                }
                val startRes = instance.start()
                if (startRes.isSuccess) {
                    if (stopRequested || !isActive) {
                        instance.stop()
                        return@launch
                    }
                    server = instance
                    ProxyRuntimeManager.setStatus(
                        status = ProxyStatus.RUNNING,
                        port = port,
                        summary = "Localhost proxy ready — syncing provider catalogs..."
                    )
                } else {
                    val err = startRes.exceptionOrNull()
                    if (ProxyRuntimeManager.isPortListening(port, 160)) {
                        instance.destroy()
                        ProxyRuntimeManager.setStatus(status = ProxyStatus.RUNNING, port = port)
                    } else {
                        instance.destroy()
                        if (!stopRequested) {
                            ProxyRuntimeManager.setStatus(
                                status = ProxyStatus.ERROR,
                                port = port,
                                errorMessage = err?.message ?: "Failed to bind port $port"
                            )
                        }
                        return@launch
                    }
                }
            }

            // Sync provider catalogs in the background after the loopback socket is already accepting requests.
            val syncResult = runCatching { RepoProviderSyncService(applicationContext).syncFromRepo() }.getOrNull()
            if (syncResult != null && !stopRequested && isActive) {
                ProxyRuntimeManager.updateSyncedCounts(
                    providersCount = syncResult.providersCount,
                    modelsCount = syncResult.modelsCount,
                    summary = syncResult.summary
                )
            }
        }
    }

    private fun stopProxy() {
        stopRequested = true
        bootJob?.cancel()
        bootJob = null
        server?.stop()
        server = null
        ProxyRuntimeManager.setStatus(ProxyStatus.STOPPED)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.proxy_service_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.proxy_service_channel_desc)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(port: Int): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, LocalProxyService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("ArchCode Localhost Running")
            .setContentText("http://127.0.0.1:$port · Open in Chrome")
            .setOngoing(true)
            .setContentIntent(openAppIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    override fun onDestroy() {
        stopRequested = true
        bootJob?.cancel()
        bootJob = null
        server?.destroy()
        server = null
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "archcode_proxy_channel"
        private const val NOTIFICATION_ID = 1082
        const val ACTION_START = "com.example.proxy.START"
        const val ACTION_STOP = "com.example.proxy.STOP"
        const val EXTRA_PORT = "extra_port"

        fun start(context: Context, port: Int = 8082) {
            val intent = Intent(context, LocalProxyService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_PORT, port)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, LocalProxyService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
