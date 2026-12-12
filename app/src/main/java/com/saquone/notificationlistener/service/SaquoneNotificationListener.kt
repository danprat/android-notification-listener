package com.saquone.notificationlistener.service

import android.app.Notification
import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.saquone.notificationlistener.container
import com.saquone.notificationlistener.data.parseAmount
import com.saquone.notificationlistener.util.ListenerProbe
import com.saquone.notificationlistener.work.WorkScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Menyimpan notifikasi ke Room SEBELUM apa pun menyentuh jaringan. Offline atau proses mati tepat
 * setelahnya = tidak ada yang hilang. Tidak ada parsing di sini; teks mentah diteruskan apa adanya.
 */
class SaquoneNotificationListener : NotificationListenerService() {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  override fun onNotificationPosted(sbn: StatusBarNotification) {
    if (handleProbe(sbn)) return
    scope.launch { ingest(sbn) }
  }

  /**
   * Sapu notifikasi yang sudah ada di shade saat binding. Tanpa ini, notifikasi yang datang selagi
   * listener tidak ter-bind (proses dimatikan OEM, rebind setelah update OS) hilang permanen —
   * [onNotificationPosted] hanya dipanggil untuk notifikasi baru. Duplikat ditangani unique index.
   */
  override fun onListenerConnected() {
    scope.launch {
      val active = runCatching { activeNotifications }.getOrNull() ?: return@launch
      for (sbn in active) {
        if (handleProbe(sbn)) continue
        ingest(sbn)
      }
    }
  }

  override fun onListenerDisconnected() {
    requestRebind(ComponentName(this, SaquoneNotificationListener::class.java))
  }

  /** Notifikasi milik sendiri = probe [ListenerProbe]. Ditandai, dibatalkan, tidak diteruskan. */
  private fun handleProbe(sbn: StatusBarNotification): Boolean {
    if (sbn.packageName != packageName) return false
    ListenerProbe.markSeen(System.currentTimeMillis())
    runCatching { cancelNotification(sbn.key) }
    return true
  }

  private suspend fun ingest(sbn: StatusBarNotification) {
    val activeGateways = container.catalog.current()
    val gateway = activeGateways.firstOrNull { sbn.packageName in it.packages } ?: return
    if (sbn.packageName !in container.settings.watchedNow()) return
    val extras = sbn.notification.extras
    val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
    val text = joinBodyText(
      extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
      extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
    )
    if (title.isBlank() && text.isBlank()) return

    // Nominal dibaca lokal hanya untuk ditampilkan di log; server tetap menghitung ulang sendiri.
    val amount = parseAmount(gateway.patterns, "$title $text")
    container.outbox.enqueue(sbn.packageName, title, text, sbn.postTime, amount)
    WorkScheduler.flushNow(applicationContext)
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
