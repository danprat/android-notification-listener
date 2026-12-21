package com.saquone.notificationlistener.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.saquone.notificationlistener.MainActivity
import com.saquone.notificationlistener.container
import com.saquone.notificationlistener.util.DeviceHealthChecks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Mode Siaga Pembayaran (Anti-Sleep) opsional untuk perangkat kasir/standby.
 *
 * Menjaga tiga hal saat layar mati lama (khususnya di ROM OEM agresif seperti Realme/ColorOS dan
 * MIUI):
 * 1. Foreground service (`specialUse`) agar pembunuh/pembeku latar belakang OEM tidak membekukan
 *    proses listener.
 * 2. `PARTIAL_WAKE_LOCK` agar CPU tidak masuk tidur dalam sementara layar tetap mati gelap.
 * 3. `WifiLock` (`WIFI_MODE_FULL_LOW_LATENCY`) agar radio Wi-Fi tidak diputus saat idle, sehingga
 *    koneksi FCM aplikasi merchant dan webhook keluar sama-sama tetap responsif.
 *
 * Konsumsi baterai akan lebih tinggi saat aktif; karena itu fitur ini bersifat opt-in dan bisa
 * dimatikan kapan saja dari UI maupun tombol "Matikan" di notifikasi.
 */
class KeepAliveService : Service() {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private var wakeLock: PowerManager.WakeLock? = null
  private var wifiLock: WifiManager.WifiLock? = null
  private var watchdogJob: Job? = null
  @Volatile private var destroyed = false

  override fun onCreate() {
    super.onCreate()
    startForegroundCompat()
    acquireLocks()
    _running.value = true
    startWatchdog()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_STOP) {
      scope.launch {
        runCatching { applicationContext.container.settings.setKeepAlive(false) }
        stopSelf()
      }
      return START_NOT_STICKY
    }

    startForegroundCompat()
    acquireLocks()
    _running.value = true
    if (watchdogJob?.isActive != true) {
      startWatchdog()
    }

    // Jika dihidupkan ulang oleh OS lewat START_STICKY, pastikan preferensi user memang masih ON.
    if (intent == null) {
      scope.launch {
        if (!applicationContext.container.settings.keepAliveNow()) {
          stopSelf()
        }
      }
    }
    return START_STICKY
  }

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onDestroy() {
    destroyed = true
    _running.value = false
    watchdogJob?.cancel()
    scope.cancel()
    releaseLocks()
    super.onDestroy()
  }

  private fun startForegroundCompat() {
    ensureChannel()
    val notification = buildNotification()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    } else {
      startForeground(NOTIFICATION_ID, notification)
    }
  }

  private fun ensureChannel() {
    NotificationManagerCompat.from(this).createNotificationChannel(
      NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
        .setName("Mode Siaga Pembayaran")
        .setDescription("Menjaga pembaca notifikasi dan Wi-Fi tetap bangun saat layar mati.")
        .setShowBadge(false)
        .build()
    )
  }

  private fun buildNotification(): Notification {
    val openIntent =
      PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    val stopIntent =
      PendingIntent.getService(
        this,
        1,
        Intent(this, KeepAliveService::class.java).setAction(ACTION_STOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setContentTitle("Mode Siaga Pembayaran aktif")
      .setContentText("Menjaga listener & Wi-Fi tetap bangun saat layar mati.")
      .setSmallIcon(android.R.drawable.stat_notify_sync)
      .setContentIntent(openIntent)
      .addAction(0, "Matikan", stopIntent)
      .setOngoing(true)
      .setSilent(true)
      .setPriority(NotificationCompat.PRIORITY_LOW)
      .build()
  }

  /**
   * Memakai `acquire()` tanpa timeout (bukan `acquire(timeout)` yang diperpanjang berkala).
   *
   * Alasan nyata (terverifikasi di Realme RMX1851 / Android 11): di AOSP, `WakeLock.acquire(ms)`
   * mem-post `mReleaser` baru tanpa membatalkan `mReleaser` sebelumnya pada objek yang sama.
   * Akibatnya saat watchdog memperpanjang lock di menit ke-5, timer lama tetap menembak di menit
   * ke-10 lalu timer kedua menembak 2 detik setelah re-acquire di menit ke-15 — lock mati, CPU
   * tidur, dan `delay()` watchdog ikut membeku. Karena ini Foreground Service opt-in dengan
   * notifikasi permanen & tombol "Matikan", `acquire()` + pelepasan pasti di [onDestroy] jauh
   * lebih aman dan dapat diprediksi.
   */
  @SuppressLint("WakelockTimeout")
  @Synchronized
  private fun acquireLocks() {
    if (destroyed) return
    if (wakeLock?.isHeld != true) {
      val pm = applicationContext.getSystemService(POWER_SERVICE) as? PowerManager
      wakeLock =
        runCatching {
          (wakeLock ?: pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Saquone:KeepAliveCpu"))?.apply {
            setReferenceCounted(false)
            acquire()
          }
        }.getOrNull()
    }
    if (wifiLock?.isHeld != true) {
      val wm = applicationContext.getSystemService(WIFI_SERVICE) as? WifiManager
      val mode =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
          @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
      wifiLock =
        runCatching {
          wm?.createWifiLock(mode, "Saquone:KeepAliveWifi")?.apply {
            setReferenceCounted(false)
            acquire()
          }
        }.getOrNull()
    }
  }

  @Synchronized
  private fun releaseLocks() {
    if (wifiLock?.isHeld == true) {
      runCatching { wifiLock?.release() }
    }
    wifiLock = null
    if (wakeLock?.isHeld == true) {
      runCatching { wakeLock?.release() }
    }
    wakeLock = null
  }

  /**
   * Penjaga berkala: memastikan listener di-rebind bila sempat terlepas oleh OEM, sekaligus
   * menguras antrean outbox tertunda tanpa menunggu siklus 15 menit WorkManager.
   */
  private fun startWatchdog() {
    watchdogJob?.cancel()
    watchdogJob =
      scope.launch {
        while (isActive) {
          delay(WATCHDOG_INTERVAL_MS)
          acquireLocks()
          if (
            DeviceHealthChecks.isNotificationListenerEnabled(applicationContext) &&
              !SaquoneNotificationListener.isConnected
          ) {
            SaquoneNotificationListener.requestRebind(applicationContext)
          }
          runCatching { applicationContext.container.outbox.flush() }
        }
      }
  }

  companion object {
    private const val TAG = "KeepAliveService"
    private const val CHANNEL_ID = "keep_alive_standby"
    private const val NOTIFICATION_ID = 2
    private const val ACTION_STOP = "com.saquone.notificationlistener.action.STOP_KEEP_ALIVE"
    private const val WATCHDOG_INTERVAL_MS = 5L * 60 * 1000

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    fun start(context: Context): Boolean =
      runCatching {
        ContextCompat.startForegroundService(context.applicationContext, Intent(context, KeepAliveService::class.java))
        true
      }.onFailure { e -> Log.w(TAG, "gagal menjalankan Mode Siaga", e) }.getOrDefault(false)

    fun stop(context: Context) {
      runCatching { context.applicationContext.stopService(Intent(context, KeepAliveService::class.java)) }
    }
  }
}
