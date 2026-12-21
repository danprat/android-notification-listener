package com.saquone.notificationlistener.service

import android.annotation.SuppressLint
import android.app.AlarmManager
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
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.saquone.notificationlistener.MainActivity
import com.saquone.notificationlistener.container
import com.saquone.notificationlistener.util.DeviceHealthChecks
import com.saquone.notificationlistener.util.DozeController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
  private var tickCount = 0
  @Volatile private var destroyed = false

  override fun onCreate() {
    super.onCreate()
    startForegroundCompat()
    acquireLocks()
    _running.value = true
    scheduleNextTick(INITIAL_HEARTBEAT_DELAY_MS)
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

    if (intent?.action == ACTION_WATCHDOG_TICK) {
      handleWatchdogTick()
      scheduleNextTick(FCM_HEARTBEAT_INTERVAL_MS)
      return START_STICKY
    }

    scheduleNextTick(INITIAL_HEARTBEAT_DELAY_MS)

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
    cancelNextTick()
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
   * Penjaga berkala berbasis `AlarmManager` (`ELAPSED_REALTIME_WAKEUP`), bukan coroutine `delay()`:
   * saat ColorOS melepas `Saquone:KeepAliveCpu`, `delay()` sempat melar dari 90s ke 167s sehingga
   * router/ISP sempat memutus socket TCP `:5228`.
   *
   * - Tiap 62 detik: kirim heartbeat FCM (`GTALK_HEARTBEAT` + `MCS_HEARTBEAT`) ke Google Play
   *   Services. Terverifikasi di RMX1851, GMS mengabaikan broadcast kedua jika jedanya <60s
   *   (membuat interval 45s melompat menjadi 90s dan melewati NAT timeout router), sedangkan 62s
   *   lolos cooldown GMS sekaligus tetap menjaga koneksi di bawah timeout NAT ~75–90s.
   * - Tiap ~4 menit (setiap 4 siklus): perbarui lock, pastikan listener tetap ter-bind, dan
   *   kuras antrean outbox tertunda tanpa menunggu siklus 15 menit WorkManager.
   */
  private fun handleWatchdogTick() {
    val pm = applicationContext.getSystemService(POWER_SERVICE) as? PowerManager
    val tickLock =
      runCatching {
        pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Saquone:HeartbeatTick")?.apply {
          setReferenceCounted(false)
          acquire(TICK_WAKELOCK_TIMEOUT_MS)
        }
      }.getOrNull()
    val currentTick = ++tickCount
    scope.launch {
      try {
        sendFcmHeartbeat()
        if (currentTick % WATCHDOG_FLUSH_EVERY_TICKS == 0) {
          acquireLocks()
          if (
            DeviceHealthChecks.isNotificationListenerEnabled(applicationContext) &&
              !SaquoneNotificationListener.isConnected
          ) {
            SaquoneNotificationListener.requestRebind(applicationContext)
          }
          runCatching { applicationContext.container.outbox.flush() }
        }
      } finally {
        if (tickLock?.isHeld == true) {
          runCatching { tickLock.release() }
        }
      }
    }
  }

  private fun scheduleNextTick(delayMs: Long) {
    if (destroyed) return
    val am = getSystemService(ALARM_SERVICE) as? AlarmManager ?: return
    val triggerAtEpoch = System.currentTimeMillis() + delayMs
    val pi = watchdogPendingIntent()
    val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
    runCatching {
      if (canExact) {
        // Memakai setAlarmClock() alih-alih setExactAndAllowWhileIdle():
        // terverifikasi di Realme RMX1851 / Android 11, ColorOS menyelaraskan (align) alarm
        // setExactAndAllowWhileIdle hingga +4 menit saat layar mati, sedangkan AlarmClock
        // dijalankan tepat waktu agar heartbeat FCM tetap di bawah NAT timeout router (~60s).
        val showIntent =
          PendingIntent.getActivity(
            this,
            WATCHDOG_REQUEST_CODE + 1,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
          )
        am.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAtEpoch, showIntent), pi)
      } else {
        am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + delayMs, pi)
      }
    }.onFailure { e -> Log.w(TAG, "gagal menjadwalkan heartbeat FCM", e) }
  }

  private fun cancelNextTick() {
    val am = getSystemService(ALARM_SERVICE) as? AlarmManager ?: return
    runCatching { am.cancel(watchdogPendingIntent()) }
  }

  private fun watchdogPendingIntent(): PendingIntent =
    PendingIntent.getService(
      this,
      WATCHDOG_REQUEST_CODE,
      Intent(this, KeepAliveService::class.java).setAction(ACTION_WATCHDOG_TICK),
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

  private fun sendFcmHeartbeat() {
    if (DozeController.sendFcmHeartbeat(applicationContext)) return
    // Fallback bila Shizuku tidak tersedia: coba kirim broadcast langsung (PNF-style).
    runCatching {
      applicationContext.sendBroadcast(
        Intent(DozeController.ACTION_GTALK_HEARTBEAT).setPackage(DozeController.GMS_PACKAGE)
      )
      applicationContext.sendBroadcast(
        Intent(DozeController.ACTION_MCS_HEARTBEAT).setPackage(DozeController.GMS_PACKAGE)
      )
    }
  }

  companion object {
    private const val TAG = "KeepAliveService"
    private const val CHANNEL_ID = "keep_alive_standby"
    private const val NOTIFICATION_ID = 2
    private const val WATCHDOG_REQUEST_CODE = 200
    private const val ACTION_STOP = "com.saquone.notificationlistener.action.STOP_KEEP_ALIVE"
    private const val ACTION_WATCHDOG_TICK = "com.saquone.notificationlistener.action.WATCHDOG_TICK"
    private const val INITIAL_HEARTBEAT_DELAY_MS = 5_000L
    private const val FCM_HEARTBEAT_INTERVAL_MS = 62_000L
    private const val TICK_WAKELOCK_TIMEOUT_MS = 10_000L
    private const val WATCHDOG_FLUSH_EVERY_TICKS = 4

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
