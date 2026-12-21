package com.saquone.notificationlistener.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.saquone.notificationlistener.container
import com.saquone.notificationlistener.data.Endpoint
import com.saquone.notificationlistener.data.Event
import com.saquone.notificationlistener.data.GatewayEntity
import com.saquone.notificationlistener.service.KeepAliveService
import com.saquone.notificationlistener.util.DeviceHealthChecks
import com.saquone.notificationlistener.util.DozeController
import com.saquone.notificationlistener.util.ListenerProbe
import com.saquone.notificationlistener.util.OemGuidance
import com.saquone.notificationlistener.work.WorkScheduler
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

/** Satu aplikasi gateway: sudah terpasang atau belum, dan sedang dibaca atau tidak. */
data class GatewayApp(
  val packageName: String,
  val label: String,
  val gatewayLabel: String,
  val installed: Boolean,
  val watched: Boolean,
  /** Pola sudah dicocokkan dengan teks notifikasi asli, bukan tebakan. */
  val verified: Boolean,
)

data class UiState(
  val endpoint: Endpoint = Endpoint("", ""),
  val endpointLoaded: Boolean = false,
  val listenerEnabled: Boolean = false,
  val batteryExempt: Boolean = false,
  val keepAliveEnabled: Boolean = false,
  val keepAliveRunning: Boolean = false,
  val shizukuStatus: DozeController.ShizukuStatus = DozeController.ShizukuStatus.NOT_INSTALLED,
  val shizukuAntiDozeEnabled: Boolean = false,
  val deepDozeDisabled: Boolean? = null,
  val probe: ListenerProbe.Result? = null,
  val probeRunning: Boolean = false,
  val apps: List<GatewayApp> = emptyList(),
  val appsLoading: Boolean = true,
  val catalogSize: Int = 0,
  val catalogSyncing: Boolean = false,
  val events: List<Event> = emptyList(),
  val pendingCount: Int = 0,
  val eventLimit: Int = 20,
  val hasMoreEvents: Boolean = true,
  val isRefreshing: Boolean = false,
  val message: String? = null,
) {
  val watchedCount: Int
    get() = apps.count { it.watched }

  val installedCount: Int
    get() = apps.count { it.installed }
}

class ListenerViewModel(app: Application) : AndroidViewModel(app) {

  private val container = app.container
  private val _state = MutableStateFlow(UiState())
  val state: StateFlow<UiState> = _state.asStateFlow()

  private val _eventLimit = MutableStateFlow(20)

  val oemTip: OemGuidance.OemTip = OemGuidance.forManufacturer()

  private val shizukuBinderReceived = Shizuku.OnBinderReceivedListener { refreshShizukuState() }
  private val shizukuBinderDead = Shizuku.OnBinderDeadListener { refreshShizukuState() }
  private val shizukuPermissionListener =
    Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
      if (requestCode != DozeController.REQUEST_CODE_SHIZUKU) return@OnRequestPermissionResultListener
      if (grantResult == PackageManager.PERMISSION_GRANTED) {
        _state.update { it.copy(message = "Izin Shizuku diberikan.") }
      } else {
        _state.update { it.copy(message = "Izin Shizuku ditolak.") }
      }
      refreshShizukuState()
    }

  init {
    viewModelScope.launch {
      container.settings.endpoint.collect { e -> _state.update { it.copy(endpoint = e, endpointLoaded = true) } }
    }
    viewModelScope.launch {
      @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
      _eventLimit.flatMapLatest { limit -> container.events.recentPaged(limit) }
        .collect { l ->
          _state.update { it.copy(events = l, hasMoreEvents = l.size >= _eventLimit.value) }
        }
    }
    viewModelScope.launch { container.events.pendingCount().collect { c -> _state.update { it.copy(pendingCount = c) } } }
    viewModelScope.launch { container.settings.watched.collect { refreshApps(it) } }
    viewModelScope.launch { container.settings.keepAlive.collect { on -> _state.update { it.copy(keepAliveEnabled = on) } } }
    viewModelScope.launch {
      container.settings.shizukuAntiDoze.collect { on -> _state.update { it.copy(shizukuAntiDozeEnabled = on) } }
    }
    viewModelScope.launch { KeepAliveService.running.collect { alive -> _state.update { it.copy(keepAliveRunning = alive) } } }
    viewModelScope.launch { syncCatalog(silent = true) }
    runCatching {
      Shizuku.addBinderReceivedListenerSticky(shizukuBinderReceived)
      Shizuku.addBinderDeadListener(shizukuBinderDead)
      Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
    }
    WorkScheduler.schedulePeriodic(app)
  }

  override fun onCleared() {
    runCatching {
      Shizuku.removeBinderReceivedListener(shizukuBinderReceived)
      Shizuku.removeBinderDeadListener(shizukuBinderDead)
      Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
    }
    super.onCleared()
  }

  fun loadMoreEvents() {
    if (_state.value.hasMoreEvents) {
      val nextLimit = _eventLimit.value + 20
      _eventLimit.value = nextLimit
      _state.update { it.copy(eventLimit = nextLimit) }
    }
  }

  fun refreshLogs() {
    viewModelScope.launch {
      _state.update { it.copy(isRefreshing = true) }
      withContext(Dispatchers.IO) {
        container.outbox.flush()
        container.catalog.sync()
      }
      _state.update { it.copy(isRefreshing = false, message = "Data & verifikasi diperbarui dari qris-server.") }
    }
  }

  fun refreshAppsPage() {
    viewModelScope.launch {
      _state.update { it.copy(isRefreshing = true) }
      syncCatalog(silent = false)
      _state.update { it.copy(isRefreshing = false) }
    }
  }

  /** Ambil aturan parser terbaru dari qris-server dan simpan permanen ke Room DB. */
  fun updateParserRules() {
    viewModelScope.launch {
      _state.update { it.copy(catalogSyncing = true) }
      val result = withContext(Dispatchers.IO) { container.catalog.sync() }
      _state.update { it.copy(catalogSyncing = false) }
      refreshApps(container.settings.watchedNow())
      val msg = result.fold(
        onSuccess = { n -> "Aturan parser berhasil diperbarui & disimpan ke Room DB ($n gateway)." },
        onFailure = { e -> "Gagal update parser: ${e.message}. Tetap menggunakan aturan tersimpan di Room." }
      )
      _state.update { it.copy(message = msg) }
    }
  }

  fun refreshPermissions() {
    val context = getApplication<Application>()
    _state.update {
      it.copy(
        listenerEnabled = DeviceHealthChecks.isNotificationListenerEnabled(context),
        batteryExempt = DeviceHealthChecks.isIgnoringBatteryOptimizations(context),
      )
    }
    refreshShizukuState()
    viewModelScope.launch {
      if (container.settings.keepAliveNow() && !KeepAliveService.running.value) {
        KeepAliveService.start(context)
      }
    }
  }

  private fun refreshShizukuState() {
    val context = getApplication<Application>()
    viewModelScope.launch {
      val (status, disabled) =
        withContext(Dispatchers.IO) {
          val s = DozeController.status(context)
          val d = if (s == DozeController.ShizukuStatus.READY) DozeController.isDeepDozeDisabled(context) else null
          s to d
        }
      _state.update { it.copy(shizukuStatus = status, deepDozeDisabled = disabled) }
    }
  }

  fun setShizukuAntiDoze(disableDoze: Boolean) {
    val context = getApplication<Application>()
    viewModelScope.launch {
      container.settings.setShizukuAntiDoze(disableDoze)
      val result = withContext(Dispatchers.IO) { DozeController.setDozeDisabled(context, disableDoze) }
      val msg =
        result.fold(
          onSuccess = { off ->
            if (off) "Deep & Light Doze dimatikan lewat Shizuku (layar tetap mati total)."
            else "Doze dikembalikan ke normal sistem."
          },
          onFailure = { e -> "Gagal mengatur Doze via Shizuku: ${e.message ?: "kesalahan tidak diketahui"}" },
        )
      _state.update { it.copy(message = msg) }
      refreshShizukuState()
    }
  }

  fun requestShizukuPermission() = DozeController.requestPermission()

  fun openShizukuOrDownload() = DozeController.openShizukuOrDownload(getApplication())

  fun setKeepAlive(enabled: Boolean) {
    viewModelScope.launch {
      container.settings.setKeepAlive(enabled)
      val context = getApplication<Application>()
      if (enabled) {
        val started = KeepAliveService.start(context)
        val msg =
          if (started) "Mode Siaga aktif — CPU & Wi-Fi dijaga tetap bangun saat layar mati."
          else "Mode Siaga disimpan, tapi OS menolak layanan latar belakang. Matikan optimasi baterai dulu."
        _state.update { it.copy(message = msg) }
      } else {
        KeepAliveService.stop(context)
        _state.update { it.copy(message = "Mode Siaga dimatikan.") }
      }
    }
  }

  fun saveEndpoint(url: String, secret: String) {
    viewModelScope.launch {
      container.settings.saveEndpoint(url, secret)
      syncCatalog(silent = true)
    }
  }

  fun sendTest(url: String, secret: String) {
    viewModelScope.launch {
      val result = withContext(Dispatchers.IO) { container.outbox.sendTest(Endpoint(url.trim(), secret.trim())) }
      val message =
        result.fold(
          onSuccess = { code ->
            if (code in 200..299) "Berhasil — server menjawab HTTP $code."
            else "Server menjawab HTTP $code. Endpoint tercapai, tapi menolak."
          },
          onFailure = { "Gagal terhubung: ${it.message ?: "periksa URL dan koneksi"}" },
        )
      _state.update { it.copy(message = message) }
    }
  }

  /** Ambil katalog terbaru dari server; gagal = tetap pakai yang tersimpan. */
  fun syncCatalog(silent: Boolean = false) {
    viewModelScope.launch {
      if (!silent) _state.update { it.copy(catalogSyncing = true) }
      val result = withContext(Dispatchers.IO) { container.catalog.sync() }
      _state.update { it.copy(catalogSyncing = false) }
      refreshApps(container.settings.watchedNow())
      if (!silent) {
        _state.update {
          it.copy(
            message =
              result.fold(
                onSuccess = { n -> "Katalog diperbarui — $n gateway." },
                onFailure = { e -> "Gagal ambil katalog: ${e.message}. Memakai salinan tersimpan." },
              )
          )
        }
      }
    }
  }

  fun setWatched(pkg: String, on: Boolean) {
    viewModelScope.launch { container.settings.setWatched(pkg, on) }
  }

  fun runProbe() {
    viewModelScope.launch {
      _state.update { it.copy(probeRunning = true) }
      val result = ListenerProbe.run(getApplication())
      _state.update { it.copy(probe = result, probeRunning = false) }
    }
  }

  fun flushNow() {
    WorkScheduler.flushNow(getApplication(), replace = true)
    _state.update { it.copy(message = "Pengiriman dijadwalkan.") }
  }

  fun clearLog() {
    viewModelScope.launch { container.events.clear() }
  }

  fun messageShown() = _state.update { it.copy(message = null) }

  fun openListenerSettings() = DeviceHealthChecks.openNotificationListenerSettings(getApplication())

  fun openBatterySettings() = DeviceHealthChecks.openBatteryOptimizationRequest(getApplication())

  fun openAutostartSettings() = DeviceHealthChecks.openAutostartSettings(getApplication(), oemTip)


  /**
   * Yang ditampilkan HANYA aplikasi yang ada di katalog — bukan seluruh isi HP. Daftarnya datang
   * dari qris-server, jadi menambah dukungan gateway baru tidak butuh rilis ulang APK.
   */
  private suspend fun refreshApps(watched: Set<String>) {
    val pm = getApplication<Application>().packageManager
    val gateways: List<GatewayEntity> = container.catalog.current()
    val apps =
      withContext(Dispatchers.IO) {
        buildGatewayApps(gateways, watched) { pkg ->
          runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrNull()
        }
      }
    _state.update { it.copy(apps = apps, appsLoading = false, catalogSize = gateways.size) }
  }
}

/**
 * Daftar baris untuk tab Aplikasi: satu baris per package, diurutkan yang sedang dipantau lebih dulu.
 *
 * [labelFor] mengembalikan nama aplikasi, atau `null` kalau package tidak terpasang di HP ini.
 *
 * **Satu package bisa muncul di lebih dari satu gateway.** Katalog datang dari jaringan dan tidak
 * menjamin keunikan — misalnya satu aplikasi merchant yang menangani QRIS sekaligus e-wallet. Dulu
 * hal itu membuat `LazyColumn(key = { it.packageName })` melempar
 * `IllegalArgumentException: Key "..." was already used`, dan seluruh aplikasi crash begitu tab
 * Aplikasi dibuka. Sekarang tiap package hanya muncul sekali; kalau ada beberapa gateway yang
 * mengklaimnya, yang `verified` didahulukan supaya label pola yang benar yang dipakai.
 */
internal fun buildGatewayApps(
  gateways: List<GatewayEntity>,
  watched: Set<String>,
  labelFor: (String) -> String?,
): List<GatewayApp> =
  gateways
    .flatMap { g -> g.packages.map { pkg -> g to pkg } }
    // `sortedByDescending` stabil: di antara yang setara, urutan katalog dipertahankan.
    .sortedByDescending { (gateway, _) -> gateway.verified }
    .distinctBy { (_, pkg) -> pkg }
    .map { (gateway, pkg) ->
      val label = labelFor(pkg)
      GatewayApp(
        packageName = pkg,
        label = label ?: gateway.label,
        gatewayLabel = gateway.label,
        installed = label != null,
        watched = pkg in watched,
        verified = gateway.verified,
      )
    }
    .sortedWith(
      compareByDescending<GatewayApp> { it.watched }
        .thenByDescending { it.installed }
        .thenBy { it.gatewayLabel.lowercase() }
    )
