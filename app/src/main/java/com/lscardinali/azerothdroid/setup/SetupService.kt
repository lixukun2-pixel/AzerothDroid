package com.lscardinali.azerothdroid.setup

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.lscardinali.azerothdroid.MainActivity
import com.lscardinali.azerothdroid.R
import com.lscardinali.azerothdroid.realm.DataPack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Runs the one-time setup work (client data download/local import and extraction) as a
 * foreground service, so it keeps going with the screen off or the app in the background.
 * Unlike the realm, this is finite work, so it holds wake and Wi-Fi locks while it runs.
 */
class SetupService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (running) return START_NOT_STICKY
        running = true
        val localUri = if (intent?.action == ACTION_IMPORT_LOCAL) intent.data else null
        val customUrl = intent?.getStringExtra(EXTRA_URL)

        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification("准备中…", null),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
        val wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AzerothDroid:setup").apply { acquire(LOCK_TIMEOUT_MS) }
        @Suppress("DEPRECATION")
        val wifiLock = if (localUri == null) {
            (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "AzerothDroid:setup").apply { acquire() }
        } else {
            null
        }

        val installer = ClientDataInstaller(DataPack(this))
        activeInstaller = installer
        val progressUpdates = scope.launch {
            ClientDataInstaller.progress.collect { updateNotification(it) }
        }
        scope.launch {
            try {
                if (intent?.action == ACTION_IMPORT_LOCAL) {
                    if (localUri == null) {
                        ClientDataInstaller.reportFailure("未选择本地压缩包")
                    } else {
                        installer.runLocal(contentResolver, localUri)
                    }
                } else {
                    installer.run(customUrl)
                }
            } finally {
                if (activeInstaller === installer) activeInstaller = null
                progressUpdates.cancel()
                if (wakeLock.isHeld) wakeLock.release()
                if (wifiLock?.isHeld == true) wifiLock.release()
                ServiceCompat.stopForeground(this@SetupService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                running = false
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        activeInstaller?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun updateNotification(progress: ClientDataInstaller.Progress) {
        val (text, percent) = when (progress) {
            is ClientDataInstaller.Progress.Downloading -> {
                if (progress.total > 0) {
                    "正在下载客户端数据：${progress.bytes / MB} / ${progress.total / MB} MB" to
                        (progress.bytes * 100 / progress.total.coerceAtLeast(1)).toInt()
                } else {
                    "正在下载客户端数据：已下载 ${progress.bytes / MB} MB" to null
                }
            }
            is ClientDataInstaller.Progress.Extracting -> {
                when {
                    progress.total > 0 ->
                        "正在解压客户端数据：${progress.files} / ${progress.total} 个文件" to
                            (progress.files * 100 / progress.total.coerceAtLeast(1))
                    progress.totalBytes > 0 ->
                        "正在导入本地数据：${progress.bytes / MB} / ${progress.totalBytes / MB} MB（${progress.files} 个文件）" to
                            (progress.bytes * 100 / progress.totalBytes.coerceAtLeast(1)).toInt()
                    else ->
                        "正在导入本地数据：已解压 ${progress.files} 个文件" to null
                }
            }
            else -> return
        }
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text, percent))
    }

    private fun notification(text: String, percent: Int?): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.setup_channel_name), NotificationManager.IMPORTANCE_LOW),
        )
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("AzerothDroid 初始化")
            .setContentText(text)
            .setProgress(100, percent ?: 0, percent == null)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "setup"
        private const val NOTIFICATION_ID = 2
        private const val MB = 1024L * 1024
        private const val ACTION_DOWNLOAD = "com.lscardinali.azerothdroid.setup.DOWNLOAD"
        private const val ACTION_IMPORT_LOCAL = "com.lscardinali.azerothdroid.setup.IMPORT_LOCAL"
        private const val EXTRA_URL = "url"
        /** Safety net; the download plus extraction takes minutes, not hours. */
        private const val LOCK_TIMEOUT_MS = 3 * 60 * 60 * 1000L

        @Volatile private var activeInstaller: ClientDataInstaller? = null

        fun start(context: Context, url: String? = null) {
            val intent = Intent(context, SetupService::class.java).apply {
                action = ACTION_DOWNLOAD
                if (!url.isNullOrBlank()) putExtra(EXTRA_URL, url.trim())
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startLocalImport(context: Context, uri: Uri) {
            val intent = Intent(context, SetupService::class.java).apply {
                action = ACTION_IMPORT_LOCAL
                data = uri
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun cancel() {
            activeInstaller?.cancel()
        }
    }
}
