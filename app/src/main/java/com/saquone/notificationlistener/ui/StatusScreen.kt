package com.saquone.notificationlistener.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.saquone.notificationlistener.util.DozeController
import com.saquone.notificationlistener.util.ListenerProbe

import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.TimerOff
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Switch

@Composable
fun StatusScreen(
  state: UiState,
  viewModel: ListenerViewModel,
  bottomBar: @Composable () -> Unit,
  onOpenSetup: () -> Unit,
  onOpenOemGuide: (String) -> Unit,
  onOpenDarkStandby: () -> Unit,
) {
  TabScaffold(
    title = "Status",
    message = state.message,
    onMessageShown = viewModel::messageShown,
    bottomBar = bottomBar,
    actions = {
      IconButton(onClick = onOpenSetup) { Icon(Icons.Default.Settings, contentDescription = "Endpoint") }
    },
  ) { padding ->
    Column(
      Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      HealthCard(state, viewModel, onOpenOemGuide)
      StandbyModeCard(state, viewModel, onOpenOemGuide, onOpenDarkStandby)
      EndpointCard(state, onOpenSetup, viewModel)
      ParserCard(state, viewModel)
    }
  }
}

@Composable
private fun HealthCard(state: UiState, viewModel: ListenerViewModel, onOpenOemGuide: (String) -> Unit) {
  val healthy = state.listenerEnabled && state.probe != ListenerProbe.Result.NOT_DELIVERED
  val tip = viewModel.oemTip
  Card(
    colors =
      CardDefaults.cardColors(
        containerColor =
          if (healthy) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer
      ),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(if (healthy) Icons.Default.CheckCircle else Icons.Default.Error, contentDescription = null)
        Text(
          // Judul mengikuti kesehatan sesungguhnya, bukan cuma status izin — izin ada tapi
          // service tidak ter-bind adalah justru kasus yang paling menyesatkan.
          when {
            !state.listenerEnabled -> "Pembaca notifikasi mati"
            state.probe == ListenerProbe.Result.NOT_DELIVERED -> "Izin ada, layanan belum jalan"
            else -> "Pembaca notifikasi aktif"
          },
          style = MaterialTheme.typography.titleMedium,
          modifier = Modifier.padding(start = 8.dp),
        )
      }

      if (!state.listenerEnabled) {
        Text("Tanpa izin ini aplikasi tidak bisa membaca notifikasi apa pun.")
        FilledTonalButton(onClick = viewModel::openListenerSettings) { Text("Beri izin") }
      } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
          FilledTonalButton(onClick = viewModel::runProbe, enabled = !state.probeRunning) {
            if (state.probeRunning) CircularProgressIndicator(Modifier.size(16.dp).padding(end = 4.dp))
            Text("Tes sekarang")
          }
          when (state.probe) {
            ListenerProbe.Result.OK -> StatusChip("Hidup", Icons.Default.CheckCircle)
            ListenerProbe.Result.NOT_DELIVERED -> StatusChip("Tidak sampai", Icons.Default.Error)
            ListenerProbe.Result.BLOCKED_BY_OS -> StatusChip("Terblokir", Icons.Default.Warning)
            null -> Unit
          }
        }
        when (state.probe) {
          ListenerProbe.Result.NOT_DELIVERED -> {
            Text(tip.probeNotDeliveredMessage, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              FilledTonalButton(onClick = viewModel::openAutostartSettings) { Text("Buka Autostart") }
              TextButton(onClick = { onOpenOemGuide(tip.dontKillMyAppUrl) }) { Text("Panduan ${tip.vendorLabel}") }
            }
          }
          ListenerProbe.Result.BLOCKED_BY_OS -> Text(tip.probeBlockedMessage, style = MaterialTheme.typography.bodyMedium)
          else -> Unit
        }
      }

      if (!state.batteryExempt) {
        HorizontalDivider()
        Text(
          "Optimasi baterai masih aktif — sistem bisa mematikan aplikasi ini saat layar mati.",
          style = MaterialTheme.typography.bodyMedium,
        )
        TextButton(onClick = viewModel::openBatterySettings) { Text("Kecualikan dari optimasi baterai") }
      }
    }
  }
}

@Composable
private fun StatusChip(label: String, icon: ImageVector) {
  AssistChip(onClick = {}, label = { Text(label) }, leadingIcon = { Icon(icon, contentDescription = null) })
}

@Composable
private fun StandbyModeCard(
  state: UiState,
  viewModel: ListenerViewModel,
  onOpenOemGuide: (String) -> Unit,
  onOpenDarkStandby: () -> Unit,
) {
  val tip = viewModel.oemTip
  Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
          Icon(
            Icons.Default.Wifi,
            contentDescription = null,
            tint =
              if (state.keepAliveEnabled) MaterialTheme.colorScheme.primary
              else MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Column(Modifier.padding(start = 10.dp, end = 8.dp)) {
            Text("Mode Siaga Pembayaran", style = MaterialTheme.typography.titleMedium)
            Text(
              when {
                state.keepAliveEnabled && state.keepAliveRunning -> "Aktif · CPU & Wi-Fi dijaga tetap bangun"
                state.keepAliveEnabled -> "Mengaktifkan layanan siaga..."
                else -> "Mati · mode hemat baterai normal"
              },
              style = MaterialTheme.typography.bodySmall,
              color =
                if (state.keepAliveEnabled && state.keepAliveRunning) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        Switch(checked = state.keepAliveEnabled, onCheckedChange = viewModel::setKeepAlive)
      }

      Text(
        "Menjaga proses listener, CPU, dan radio Wi-Fi tetap bangun saat layar mati. " +
          "Cocok untuk HP khusus siaga pembayaran (layar tetap mati, baterai lebih boros).",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      FilledTonalButton(onClick = onOpenDarkStandby) {
        Icon(Icons.Default.DarkMode, contentDescription = null, modifier = Modifier.size(18.dp))
        Text("Buka Layar Siaga Gelap", modifier = Modifier.padding(start = 6.dp))
      }
      Text(
        "Cegah Deep Doze tanpa charger/ADB (layar hitam redup 1%, ketuk 2x untuk keluar). " +
          "Berguna untuk aplikasi merchant yang push FCM-nya berprioritas normal seperti Mitra Bukalapak.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      HorizontalDivider()
      DozeDelaySection(state, viewModel)

      if (state.keepAliveEnabled && !state.batteryExempt) {
        HorizontalDivider()
        Text(
          "Optimasi baterai masih aktif — sistem tetap bisa menidurkan CPU/Wi-Fi meski Mode Siaga menyala.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
        )
        TextButton(onClick = viewModel::openBatterySettings) { Text("Kecualikan dari optimasi baterai") }
      }

      if (state.keepAliveEnabled) {
        HorizontalDivider()
        Text("Pengaturan tambahan ${tip.vendorLabel}:", style = MaterialTheme.typography.labelLarge)
        Text(tip.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilledTonalButton(onClick = viewModel::openAutostartSettings) { Text("Buka Autostart") }
          TextButton(onClick = { onOpenOemGuide(tip.dontKillMyAppUrl) }) { Text("Panduan ${tip.vendorLabel}") }
        }
      }
    }
  }
}

@Composable
private fun DozeDelaySection(state: UiState, viewModel: ListenerViewModel) {
  val ready = state.shizukuStatus == DozeController.ShizukuStatus.READY
  val isOff = state.deepDozeDisabled == true
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
        Icon(
          Icons.Default.TimerOff,
          contentDescription = null,
          tint =
            if (isOff) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.padding(start = 10.dp, end = 8.dp)) {
          Text("Anti-Doze (Shizuku)", style = MaterialTheme.typography.titleSmall)
          Text(
            when (state.shizukuStatus) {
              DozeController.ShizukuStatus.NOT_INSTALLED -> "Shizuku belum terpasang"
              DozeController.ShizukuStatus.NOT_RUNNING -> "Shizuku terpasang, layanan belum aktif"
              DozeController.ShizukuStatus.PERMISSION_REQUIRED -> "Menunggu izin Shizuku"
              DozeController.ShizukuStatus.READY ->
                when (state.deepDozeDisabled) {
                  true -> "Aktif · Deep Doze nonaktif (layar mati total)"
                  false -> "Mati · Doze normal sistem"
                  null -> "Siap · membaca status Doze..."
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color =
              if (ready && isOff) MaterialTheme.colorScheme.primary
              else MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      Switch(
        checked = if (ready) (state.deepDozeDisabled ?: state.shizukuAntiDozeEnabled) else state.shizukuAntiDozeEnabled,
        onCheckedChange = viewModel::setShizukuAntiDoze,
        enabled = ready,
      )
    }

    when (state.shizukuStatus) {
      DozeController.ShizukuStatus.NOT_INSTALLED -> {
        Text(
          "Menjalankan `cmd deviceidle disable` langsung dari HP tanpa root/Mac untuk " +
            "menghentikan Smartdoze ${viewModel.oemTip.vendorLabel}. Pasang Shizuku lalu aktifkan lewat Wireless Debugging.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = viewModel::openShizukuOrDownload) { Text("Unduh Shizuku") }
      }
      DozeController.ShizukuStatus.NOT_RUNNING -> {
        Text(
          "Buka Shizuku dan aktifkan lewat Wireless Debugging (Android 11+). Bila toggle ini ON, " +
            "Deep Doze akan otomatis dimatikan begitu Shizuku aktif.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = viewModel::openShizukuOrDownload) { Text("Buka Shizuku") }
      }
      DozeController.ShizukuStatus.PERMISSION_REQUIRED -> {
        Text(
          "Izinkan aplikasi ini memakai Shizuku agar toggle Anti-Doze bisa dijalankan.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FilledTonalButton(onClick = viewModel::requestShizukuPermission) { Text("Beri izin Shizuku") }
      }
      DozeController.ShizukuStatus.READY -> {
        Text(
          "Mematikan Deep & Light Doze langsung lewat Shizuku sehingga push FCM prioritas normal " +
            "(seperti Mitra Bukalapak) tetap turun instan dengan layar mati total.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun EndpointCard(state: UiState, onOpenSetup: () -> Unit, viewModel: ListenerViewModel) {
  Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text("Endpoint", style = MaterialTheme.typography.titleMedium)
      Text(
        state.endpoint.url.ifBlank { "Belum diatur" },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        "${state.watchedCount} aplikasi dibaca · ${state.catalogSize} gateway di katalog",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onOpenSetup) { Text("Ubah") }
        if (state.pendingCount > 0) {
          TextButton(onClick = viewModel::flushNow) {
            Icon(Icons.Default.Bolt, contentDescription = null)
            Text("Kirim ${state.pendingCount} tertunda", modifier = Modifier.padding(start = 4.dp))
          }
        }
      }
    }
  }
}

@Composable
private fun ParserCard(state: UiState, viewModel: ListenerViewModel) {
  Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.Build, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(
          "Parser Notifikasi (Room DB)",
          style = MaterialTheme.typography.titleMedium,
          modifier = Modifier.padding(start = 8.dp),
        )
      }
      Text(
        "Aturan regex parser tersimpan di database Room HP. Klik tombol di bawah untuk mengambil aturan parser terbaru dari qris-server dan menyimpannya ke Room.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      FilledTonalButton(
        onClick = viewModel::updateParserRules,
        enabled = !state.catalogSyncing,
        modifier = Modifier.padding(top = 4.dp),
      ) {
        if (state.catalogSyncing) {
          CircularProgressIndicator(Modifier.size(16.dp).padding(end = 4.dp))
        } else {
          Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
        }
        Text("Update Parser & Simpan ke Room", modifier = Modifier.padding(start = 6.dp))
      }
    }
  }
}
