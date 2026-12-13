package com.saquone.notificationlistener.data

import android.content.Context
import java.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

/** Bentuknya sama persis dengan `catalog/gateways.json` di github.com/saquone/qris. */
@Serializable
data class GatewayDto(
  val key: String,
  val label: String,
  val packages: List<String>,
  val patterns: List<String>,
  val verified: Boolean = false,
)

/**
 * Katalog gateway. Daftar aplikasi yang didukung TIDAK ditulis di aplikasi ini — sumbernya
 * `GET <origin>/gateways` di qris-server, disimpan ke Room sebagai **cache** supaya tetap jalan
 * offline.
 *
 * Salinan bawaan di assets bukan cuma seed: ia **batas bawah** dukungan. Server boleh menambah
 * atau menimpa entri, tapi tidak pernah menghapusnya — lihat [mergeCatalog].
 */
class Catalog(
  private val context: Context,
  private val settings: Settings,
  private val dao: GatewayDao,
  private val eventDao: EventDao,
) {

  private val http = OkHttpClient()
  private val json = Json { ignoreUnknownKeys = true }

  /** Katalog bawaan APK — batas bawah dukungan. Dibaca sekali per proses. */
  private val baseline: List<GatewayDto> by lazy { bundled() }

  /**
   * Katalog tersimpan. Room kosong = seed dari assets. Room yang kehilangan entri bawaan (sisa
   * sinkron versi lama, lihat [mergeCatalog]) diisi ulang di sini supaya dukungan pulih tanpa
   * menunggu tombol sinkron ditekan lagi.
   */
  suspend fun current(): List<GatewayEntity> {
    val stored = dao.all()
    if (stored.isEmpty()) {
      save(baseline)
      return dao.all()
    }
    val present = stored.mapTo(HashSet()) { it.key }
    val missing = baseline.filter { it.key !in present }
    if (missing.isEmpty()) return stored
    val now = System.currentTimeMillis()
    dao.upsert(missing.map { it.toEntity(now) })
    return dao.all()
  }

  fun flow() = dao.allFlow()

  private fun bundled(): List<GatewayDto> =
    context.assets.open("gateways.json").use { json.decodeFromString(it.readBytes().decodeToString()) }

  private suspend fun save(list: List<GatewayDto>) {
    if (list.isEmpty()) return
    val now = System.currentTimeMillis()
    dao.upsert(list.map { it.toEntity(now) })
    dao.deleteMissing(list.map { it.key })
    val validPackages = list.flatMap { it.packages }.toSet()
    settings.pruneWatched(validPackages)
    // `NOT IN ()` bukan SQL yang sah: daftar kosong harus dilewati, bukan dikirim ke SQLite.
    if (validPackages.isNotEmpty()) eventDao.purgeUnmatchedPackages(validPackages.toList())
  }

  /**
   * Ambil katalog terbaru dari server. Gagal = tetap pakai yang tersimpan; katalog basi jauh
   * lebih baik daripada aplikasi yang tidak bisa dipakai saat server mati.
   */
  suspend fun sync(): Result<Int> {
    val endpoint = settings.endpointNow()
    if (!endpoint.isConfigured) return Result.failure(IOException("endpoint belum diatur"))
    val url = endpoint.url.toGatewaysUrl() ?: return Result.failure(IOException("URL endpoint tidak valid"))
    return runCatching {
      val body =
        http.newCall(Request.Builder().url(url).build()).execute().use {
          if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
          it.body.string()
        }
      val remote = json.decodeFromString<List<GatewayDto>>(body)
      if (remote.isEmpty()) throw IOException("katalog kosong")
      // Server hanya boleh MENAMBAH atau MENIMPA entri bawaan APK, tidak menghapusnya.
      val merged = mergeCatalog(baseline, remote)
      save(merged)
      merged.size
    }
  }
}

private fun GatewayDto.toEntity(syncedAt: Long) =
  GatewayEntity(key, label, packages, patterns, verified, syncedAt)

/**
 * Gabungkan katalog bawaan APK dengan katalog server; entri server menang bila `key`-nya sama.
 *
 * Dulu `sync()` menyimpan daftar server apa adanya lalu memanggil `deleteMissing()`. Begitu
 * server difokuskan ke satu gateway (DANA saja), tombol "Update Parser & Simpan ke Room"
 * **menghapus 11 gateway lain dari Room**, mengosongkan daftar aplikasi yang dipantau
 * (`pruneWatched`), dan membuang notifikasi pending milik package itu (`purgeUnmatchedPackages`).
 * Hasilnya terlihat seperti sinkron gagal padahal ia justru berhasil menghapus.
 *
 * Aturan sekarang: daftar bawaan adalah batas bawah dukungan. Menghapus gateway dari APK berarti
 * merilis APK baru — server tidak bisa mematikan dukungan secara diam-diam.
 */
internal fun mergeCatalog(baseline: List<GatewayDto>, remote: List<GatewayDto>): List<GatewayDto> {
  val byKey = LinkedHashMap<String, GatewayDto>()
  for (g in baseline) byKey[g.key] = g
  for (g in remote) byKey[g.key] = g
  return byKey.values.toList()
}

/** `http://host:8080/notification` → `http://host:8080/gateways`. */
internal fun String.toGatewaysUrl(): String? {
  val trimmed = trimEnd('/')
  val schemeEnd = trimmed.indexOf("://").takeIf { it > 0 } ?: return null
  val pathStart = trimmed.indexOf('/', schemeEnd + 3)
  val origin = if (pathStart == -1) trimmed else trimmed.substring(0, pathStart)
  return "$origin/gateways"
}
