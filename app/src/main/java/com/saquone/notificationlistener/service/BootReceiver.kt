package com.saquone.notificationlistener.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.saquone.notificationlistener.container
import com.saquone.notificationlistener.util.DeviceHealthChecks
import com.saquone.notificationlistener.work.WorkScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Memulihkan Mode Siaga, jadwal flush periodik, dan binding listener setelah HP menyala kembali
 * (restart/mati lampu) atau aplikasi selesai diperbarui.
 */
class BootReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent?) {
    val action = intent?.action ?: return
    if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return

    val appContext = context.applicationContext
    WorkScheduler.schedulePeriodic(appContext)
    if (DeviceHealthChecks.isNotificationListenerEnabled(appContext)) {
      SaquoneNotificationListener.requestRebind(appContext)
    }

    val pendingResult = goAsync()
    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
      try {
        if (appContext.container.settings.keepAliveNow()) {
          KeepAliveService.start(appContext)
        }
      } finally {
        pendingResult.finish()
      }
    }
  }
}
