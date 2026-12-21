package com.saquone.notificationlistener.util

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import java.io.IOException
import java.lang.reflect.Method
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuRemoteProcess

/**
 * Mengendalikan Doze sistem lewat **Shizuku** (`cmd deviceidle disable/enable/enabled`).
 *
 * Kenapa memakai Shizuku (bukan `device_idle_constants` / `WRITE_SECURE_SETTINGS`):
 * - Di Realme RMX1851 (Android 11), `device_idle_constants` 7 hari tetap diterobos oleh
 *   `Smartdoze:check` + `DeviceIdleHelper` milik ColorOS dalam ~5 menit setelah layar mati.
 * - Sebaliknya, `cmd deviceidle disable` mematikan flag `mDeepEnabled`/`mLightEnabled` secara
 *   langsung dan terbukti menghentikan Deep Doze (push `priority=NORMAL` Mitra Bukalapak turun
 *   dalam ~131 ms dengan layar mati total).
 * - Karena Shizuku berjalan sebagai shell (`uid 2000`), APK bisa menjalankan perintah yang sama
 *   dari dalam aplikasi tanpa root dan tanpa perlu laptop/Mac.
 */
object DozeController {

  const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
  const val SHIZUKU_DOWNLOAD_URL = "https://shizuku.rikka.app/"
  const val REQUEST_CODE_SHIZUKU = 4712

  enum class ShizukuStatus {
    NOT_INSTALLED,
    NOT_RUNNING,
    PERMISSION_REQUIRED,
    READY,
  }

  fun status(context: Context): ShizukuStatus {
    if (!isShizukuInstalled(context)) return ShizukuStatus.NOT_INSTALLED
    val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
    if (!alive) return ShizukuStatus.NOT_RUNNING
    val granted =
      runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }
        .getOrDefault(false)
    return if (granted) ShizukuStatus.READY else ShizukuStatus.PERMISSION_REQUIRED
  }

  fun isShizukuInstalled(context: Context): Boolean =
    runCatching {
      context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
      true
    }.getOrDefault(false)

  fun requestPermission() {
    runCatching {
      if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
        Shizuku.requestPermission(REQUEST_CODE_SHIZUKU)
      }
    }
  }

  fun openShizukuOrDownload(context: Context) {
    val launch = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
    if (launch != null) {
      DeviceHealthChecks.safeStartActivity(context, launch)
    } else {
      DeviceHealthChecks.safeStartActivity(context, Intent(Intent.ACTION_VIEW, Uri.parse(SHIZUKU_DOWNLOAD_URL)))
    }
  }

  /**
   * @return `true` bila Deep Doze saat ini nonaktif (`cmd deviceidle enabled deep` → `0`),
   * `false` bila aktif (`1`), atau `null` bila gagal membaca status.
   */
  fun isDeepDozeDisabled(context: Context): Boolean? {
    if (status(context) != ShizukuStatus.READY) return null
    val result = runShell("cmd", "deviceidle", "enabled", "deep").getOrNull() ?: return null
    val enabled = parseDeviceIdleEnabled(result.stdout) ?: return null
    return !enabled
  }

  /** Jalankan `cmd deviceidle disable` (`true`) atau `cmd deviceidle enable` (`false`) via Shizuku. */
  fun setDozeDisabled(context: Context, disable: Boolean): Result<Boolean> {
    return when (status(context)) {
      ShizukuStatus.NOT_INSTALLED -> Result.failure(IOException("Shizuku belum terpasang."))
      ShizukuStatus.NOT_RUNNING -> Result.failure(IOException("Layanan Shizuku belum berjalan."))
      ShizukuStatus.PERMISSION_REQUIRED -> Result.failure(SecurityException("Izin Shizuku belum diberikan."))
      ShizukuStatus.READY -> {
        val action = if (disable) "disable" else "enable"
        runShell("cmd", "deviceidle", action).mapCatching { out ->
          if (out.exitCode != 0) {
            throw IOException("cmd deviceidle $action gagal (exit ${out.exitCode}): ${out.stderr.ifBlank { out.stdout }}")
          }
          disable
        }
      }
    }
  }

  /**
   * Paksa Google Play Services mengirim heartbeat MCS (`mtalk.google.com:5228`) lewat Shizuku.
   *
   * Dipakai oleh `KeepAliveService` supaya koneksi TCP `:5228` tidak mati diam-diam akibat NAT
   * idle timeout router/ISP (penyebab delay 2–10 menit `Close err:6` meski Doze sudah mati).
   */
  fun sendFcmHeartbeat(context: Context): Boolean {
    if (status(context) != ShizukuStatus.READY) return false
    val gtalk =
      runShell(
        "am",
        "broadcast",
        "-a",
        ACTION_GTALK_HEARTBEAT,
        "-p",
        GMS_PACKAGE,
      ).getOrNull()
    val mcs =
      runShell(
        "am",
        "broadcast",
        "-a",
        ACTION_MCS_HEARTBEAT,
        "-p",
        GMS_PACKAGE,
      ).getOrNull()
    return (gtalk?.exitCode == 0) || (mcs?.exitCode == 0)
  }

  const val GMS_PACKAGE = "com.google.android.gms"
  const val ACTION_GTALK_HEARTBEAT = "com.google.android.intent.action.GTALK_HEARTBEAT"
  const val ACTION_MCS_HEARTBEAT = "com.google.android.intent.action.MCS_HEARTBEAT"

  private data class ShellOutput(val exitCode: Int, val stdout: String, val stderr: String)

  private val newProcessMethod: Method? by lazy {
    runCatching {
      Shizuku::class.java
        .getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
        .apply { isAccessible = true }
    }.getOrNull()
  }

  private fun runShell(vararg cmd: String): Result<ShellOutput> = runCatching {
    val method = newProcessMethod ?: throw IOException("Shizuku.newProcess tidak tersedia di versi API ini.")
    val proc =
      method.invoke(null, cmd, null, null) as? ShizukuRemoteProcess
        ?: throw IOException("Gagal membuat proses Shizuku.")
    try {
      val stdout = proc.inputStream.bufferedReader().use { it.readText().trim() }
      val stderr = proc.errorStream.bufferedReader().use { it.readText().trim() }
      val exitCode = proc.waitFor()
      ShellOutput(exitCode, stdout, stderr)
    } finally {
      runCatching { proc.destroy() }
    }
  }
}

/**
 * Baca output `cmd deviceidle enabled [deep|light|all]`:
 * - `1` → `true` (Doze aktif)
 * - `0` → `false` (Doze nonaktif)
 * - lainnya → `null`
 */
internal fun parseDeviceIdleEnabled(output: String): Boolean? {
  val line = output.lineSequence().map { it.trim() }.lastOrNull { it.isNotEmpty() } ?: return null
  return when (line) {
    "1" -> true
    "0" -> false
    else -> null
  }
}
