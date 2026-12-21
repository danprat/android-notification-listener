package com.saquone.notificationlistener.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.saquone.notificationlistener.container
import com.saquone.notificationlistener.data.parseAmount
import com.saquone.notificationlistener.data.parseTransactionId
import com.saquone.notificationlistener.util.ListenerProbe
import com.saquone.notificationlistener.work.WorkScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Menyimpan notifikasi ke Room SEBELUM apa pun menyentuh jaringan. Offline atau proses mati tepat
 * setelahnya = tidak ada yang hilang.
 *
 * Saat layar mati, sistem hanya menahan CPU selama [onNotificationPosted] berjalan sinkron. Karena
 * proses baca DB dan pengiriman dilakukan di coroutine, kita mengambil `PARTIAL_WAKE_LOCK` singkat
 * secara sinkron sebelum meluncurkan coroutine, langsung mencoba kirim ([Outbox.flush]), lalu jatuh
 * ke [WorkScheduler.flushNow] hanya bila pengiriman langsung gagal.
 */
class SaquoneNotificationListener : NotificationListenerService() {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  override fun onNotificationPosted(sbn: StatusBarNotification) {
    if (handleOwnNotification(sbn)) return
    launchWithWakeLock("ingest") {
      if (ingest(sbn)) {
        flushDirectOrSchedule()
      }
    }
  }

  /**
   * Sapu notifikasi yang sudah ada di shade saat binding. Tanpa ini, notifikasi yang datang selagi
   * listener tidak ter-bind (proses dimatikan OEM, rebind setelah update OS) hilang permanen —
   * [onNotificationPosted] hanya dipanggil untuk notifikasi baru. Duplikat ditangani unique index.
   */
  override fun onListenerConnected() {
    isConnected = true
    launchWithWakeLock("sweep") {
      val active = runCatching { activeNotifications }.getOrNull().orEmpty()
      for (sbn in active) {
        if (handleOwnNotification(sbn)) continue
        ingest(sbn)
      }
      flushDirectOrSchedule()
    }
  }

  override fun onListenerDisconnected() {
    isConnected = false
    requestRebind(this)
  }

  /**
   * Notifikasi milik aplikasi ini tidak pernah diteruskan ke server.
   *
   * Hanya notifikasi tes milik [ListenerProbe] (ID [ListenerProbe.NOTIFICATION_ID]) yang ditandai
   * terbaca dan dibatalkan — notifikasi layanan sendiri seperti Mode Siaga (`KeepAliveService`) dan
   * `FlushWorker` harus dibiarkan tetap tampil dan tidak boleh mencemari hasil probe.
   */
  private fun handleOwnNotification(sbn: StatusBarNotification): Boolean {
    if (sbn.packageName != packageName) return false
    if (sbn.id == ListenerProbe.NOTIFICATION_ID) {
      ListenerProbe.markSeen(System.currentTimeMillis())
      runCatching { cancelNotification(sbn.key) }
    }
    return true
  }

  private fun launchWithWakeLock(tagSuffix: String, block: suspend () -> Unit) {
    val pm = getSystemService(POWER_SERVICE) as? PowerManager
    val wakeLock =
      runCatching {
        pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Saquone:$tagSuffix")?.apply {
          setReferenceCounted(false)
          acquire(INGEST_WAKELOCK_TIMEOUT_MS)
        }
      }.getOrNull()
    scope.launch {
      try {
        block()
      } finally {
        if (wakeLock?.isHeld == true) {
          runCatching { wakeLock.release() }
        }
      }
    }
  }

  /** @return true jika notifikasi cocok dengan katalog & aplikasi terpantau lalu masuk outbox. */
  private suspend fun ingest(sbn: StatusBarNotification): Boolean {
    val activeGateways = container.catalog.current()
    val gateway = activeGateways.firstOrNull { sbn.packageName in it.packages } ?: return false
    if (sbn.packageName !in container.settings.watchedNow()) return false
    val extras = sbn.notification.extras
    val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
    val text = joinBodyText(
      extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
      extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
    )
    if (title.isBlank() && text.isBlank()) return false

    // Nominal dibaca lokal hanya untuk ditampilkan di log; server tetap menghitung ulang sendiri.
    val body = "$title $text"
    val amount = parseAmount(gateway.patterns, body)
    val txId = parseTransactionId(sbn.packageName, body)
    container.outbox.enqueue(sbn.packageName, title, text, sbn.postTime, amount, txId)
    return true
  }

  /**
   * Coba kirim langsung selagi proses dan wake lock aktif agar tidak tertunda kuota expedited/Doze
   * WorkManager. Jika jaringan sedang mati/gagal, serahkan ke WorkManager untuk retry otomatis.
   */
  private suspend fun flushDirectOrSchedule() {
    val report = container.outbox.flush()
    if (report.hasFailures) {
      WorkScheduler.flushNow(applicationContext)
    }
  }

  companion object {
    @Volatile var isConnected: Boolean = false
      private set

    private const val INGEST_WAKELOCK_TIMEOUT_MS = 20_000L

    fun requestRebind(context: Context) {
      runCatching {
        NotificationListenerService.requestRebind(
          ComponentName(context.applicationContext, SaquoneNotificationListener::class.java)
        )
      }
    }
  }
}

/**
 * Gabungkan `EXTRA_TEXT` dan `EXTRA_BIG_TEXT` tanpa mengulang isi yang sama.
 *
 * Banyak aplikasi (termasuk Mitra Bukalapak: 8 dari 8 notifikasi punya bigText) mengisi keduanya
 * dengan string identik. Menggabungkannya apa adanya menghasilkan teks dobel yang merusak unique
 * index dedup `(pkg, text, postedAt)` dan membengkakkan outbox.
 */
internal fun joinBodyText(text: CharSequence?, bigText: CharSequence?): String {
  val a = text?.toString()?.trim().orEmpty()
  val b = bigText?.toString()?.trim().orEmpty()
  // Android memotong EXTRA_TEXT dengan elipsis dan menaruh versi penuhnya di EXTRA_BIG_TEXT.
  // Buang elipsis ekor sebelum membandingkan, kalau tidak deteksi "bigText memuat text" gagal.
  val aStem = a.removeSuffix("…").removeSuffix("...").trimEnd()
  return when {
    a.isEmpty() -> b
    b.isEmpty() -> a
    a == b -> a
    // bigText versi penuh dari text yang terpotong -> ambil yang lebih informatif saja.
    aStem.isNotEmpty() && b.contains(aStem) -> b
    a.contains(b) -> a
    else -> "$a $b"
  }
}
