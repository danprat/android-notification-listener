package com.saquone.notificationlistener

import android.app.Application
import android.content.Context
import com.saquone.notificationlistener.data.Catalog
import com.saquone.notificationlistener.data.Db
import com.saquone.notificationlistener.data.Outbox
import com.saquone.notificationlistener.data.Settings
import com.saquone.notificationlistener.service.KeepAliveService
import com.saquone.notificationlistener.util.DozeController
import com.saquone.notificationlistener.work.WorkScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

class Container(context: Context) {
  private val db = Db.open(context)
  val settings = Settings(context)
  val events = db.events()
  val outbox = Outbox(events, settings)
  val catalog = Catalog(context, settings, db.gateways(), events)
}

class ListenerApp : Application() {
  val container: Container by lazy { Container(this) }
  private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private val shizukuBinderListener =
    Shizuku.OnBinderReceivedListener {
      appScope.launch {
        if (
          container.settings.shizukuAntiDozeNow() &&
            DozeController.status(this@ListenerApp) == DozeController.ShizukuStatus.READY
        ) {
          DozeController.setDozeDisabled(this@ListenerApp, true)
        }
      }
    }

  override fun onCreate() {
    super.onCreate()
    // Jadwalkan di Application.onCreate agar tetap terpasang meski proses dibangunkan OS di
    // latar belakang (tanpa membuka MainActivity/ListenerViewModel).
    WorkScheduler.schedulePeriodic(this)
    runCatching { Shizuku.addBinderReceivedListenerSticky(shizukuBinderListener) }
    appScope.launch {
      if (container.settings.keepAliveNow() && !KeepAliveService.running.value) {
        KeepAliveService.start(this@ListenerApp)
      }
    }
  }
}

val Context.container: Container
  get() = (applicationContext as ListenerApp).container
