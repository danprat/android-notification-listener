package com.saquone.notificationlistener.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.saquone.notificationlistener.container
import java.util.concurrent.TimeUnit

class FlushWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
  override suspend fun doWork(): Result {
    val report = applicationContext.container.outbox.flush()
    if (report.hasFailures && runAttemptCount < MAX_RETRY_ATTEMPTS) {
      return Result.retry()
    }
    return Result.success()
  }

  /**
   * Wajib ada, bukan opsional.
   *
   * Di Android 11 ke bawah (API < 31) `setExpedited` menjalankan worker sebagai **foreground
   * service**, dan WorkManager memanggil [getForegroundInfo] sebelum worker dijalankan. Tanpa
   * override ini, `CoroutineWorker` melempar `IllegalStateException: Not implemented`, worker
   * berakhir `FAILURE`, dan WorkManager **tidak menjadwalkan ulang** (`reschedule = false`).
   *
   * Akibatnya nyata: notifikasi pembayaran yang masuk saat layar mati tersimpan ke Room DB tapi
   * tidak pernah terkirim ke server. Terverifikasi di realme RMX1851 / Android 11 — satu-satunya
   * cara notifikasi terkirim saat itu adalah membuka aplikasi dan mengusap layar ke bawah, yang
   * memanggil `outbox.flush()` langsung tanpa WorkManager.
   *
   * Di Android 12+ method ini tidak dipanggil untuk expedited work, jadi aman.
   */
  override suspend fun getForegroundInfo(): ForegroundInfo {
    ensureChannel()
    val notification =
      NotificationCompat.Builder(applicationContext, CHANNEL_ID)
        .setContentTitle("Mengirim notifikasi pembayaran")
        .setContentText("Meneruskan antrean ke endpoint kamu.")
        .setSmallIcon(android.R.drawable.stat_notify_sync)
        .setOngoing(true)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .build()
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    } else {
      ForegroundInfo(NOTIFICATION_ID, notification)
    }
  }

  private fun ensureChannel() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val manager = applicationContext.getSystemService(NotificationManager::class.java) ?: return
    if (manager.getNotificationChannel(CHANNEL_ID) != null) return
    manager.createNotificationChannel(
      NotificationChannel(CHANNEL_ID, "Pengiriman antrean", NotificationManager.IMPORTANCE_LOW).apply {
        description = "Berjalan singkat saat meneruskan notifikasi ke server."
        setShowBadge(false)
      }
    )
  }

  private companion object {
    const val CHANNEL_ID = "flush_outbox"
    const val NOTIFICATION_ID = 1
    const val MAX_RETRY_ATTEMPTS = 5
  }
}

object WorkScheduler {

  /**
   * Default `KEEP`: flush yang sedang berjalan sudah menguras ulang baris baru (loop di [Outbox.flush]),
   * sementara kalau worker sedang menunggu backoff retry, `replace = true` (dari tombol manual user)
   * memaksa percobaan ulang langsung tanpa menunggu timer backoff.
   *
   * `RUN_AS_NON_EXPEDITED_WORK_REQUEST` supaya kerjaannya tetap jalan saat kuota expedited habis —
   * `DROP_WORK_REQUEST` akan membuangnya diam-diam.
   */
  fun flushNow(context: Context, replace: Boolean = false) {
    val request =
      OneTimeWorkRequestBuilder<FlushWorker>()
        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        .setConstraints(NETWORK_REQUIRED)
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
        .build()
    val policy = if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
    WorkManager.getInstance(context).enqueueUniqueWork(UNIQUE_FLUSH, policy, request)
  }

  /** 15 menit = minimum WorkManager untuk kerja periodik. */
  fun schedulePeriodic(context: Context) {
    val request =
      PeriodicWorkRequestBuilder<FlushWorker>(15, TimeUnit.MINUTES).setConstraints(NETWORK_REQUIRED).build()
    WorkManager.getInstance(context)
      .enqueueUniquePeriodicWork(UNIQUE_PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
  }

  private val NETWORK_REQUIRED = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
  private const val UNIQUE_FLUSH = "flush_outbox"
  private const val UNIQUE_PERIODIC = "flush_outbox_periodic"
}
