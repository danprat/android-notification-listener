package com.saquone.notificationlistener.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore("settings")

data class Endpoint(val url: String, val secret: String) {
  val isConfigured: Boolean
    get() = url.isNotBlank()
}

class Settings(private val context: Context) {

  val endpoint: Flow<Endpoint> = context.dataStore.data.map { Endpoint(it[URL].orEmpty(), it[SECRET].orEmpty()) }

  /** Package yang notifikasinya diteruskan. Kosong = tidak ada yang dibaca. */
  val watched: Flow<Set<String>> = context.dataStore.data.map { it[WATCHED] ?: emptySet() }

  /** Mode Siaga (Anti-Sleep): jaga proses, CPU, dan Wi-Fi tetap bangun saat layar mati. */
  val keepAlive: Flow<Boolean> = context.dataStore.data.map { it[KEEP_ALIVE] ?: false }

  /** Preferensi Anti-Doze otomatis lewat Shizuku (`cmd deviceidle disable`). */
  val shizukuAntiDoze: Flow<Boolean> = context.dataStore.data.map { it[SHIZUKU_ANTI_DOZE] ?: false }

  suspend fun endpointNow(): Endpoint = endpoint.first()

  suspend fun watchedNow(): Set<String> = watched.first()

  suspend fun keepAliveNow(): Boolean = keepAlive.first()

  suspend fun shizukuAntiDozeNow(): Boolean = shizukuAntiDoze.first()

  suspend fun setKeepAlive(enabled: Boolean) {
    context.dataStore.edit { it[KEEP_ALIVE] = enabled }
  }

  suspend fun setShizukuAntiDoze(enabled: Boolean) {
    context.dataStore.edit { it[SHIZUKU_ANTI_DOZE] = enabled }
  }

  suspend fun saveEndpoint(url: String, secret: String) {
    context.dataStore.edit {
      it[URL] = url.trim()
      it[SECRET] = secret.trim()
    }
  }

  suspend fun setWatched(pkg: String, on: Boolean) {
    context.dataStore.edit {
      val current = it[WATCHED] ?: emptySet()
      it[WATCHED] = if (on) current + pkg else current - pkg
    }
  }

  /** Hapus paket yang sudah tidak ada di katalog yang aktif. */
  suspend fun pruneWatched(validPackages: Set<String>) {
    context.dataStore.edit {
      val current = it[WATCHED] ?: emptySet()
      it[WATCHED] = current.intersect(validPackages)
    }
  }

  /** Katalog gateway hasil sinkron terakhir, apa adanya. Kosong = belum pernah sinkron. */
  suspend fun catalogJsonNow(): String = context.dataStore.data.first()[CATALOG].orEmpty()

  val catalogSyncedAt: Flow<Long> = context.dataStore.data.map { it[CATALOG_AT] ?: 0L }

  suspend fun saveCatalogJson(raw: String) {
    context.dataStore.edit {
      it[CATALOG] = raw
      it[CATALOG_AT] = System.currentTimeMillis()
    }
  }

  private companion object {
    val URL = stringPreferencesKey("endpoint_url")
    val SECRET = stringPreferencesKey("endpoint_secret")
    val WATCHED = stringSetPreferencesKey("watched_packages")
    val KEEP_ALIVE = booleanPreferencesKey("keep_alive_enabled")
    val SHIZUKU_ANTI_DOZE = booleanPreferencesKey("shizuku_anti_doze_enabled")
    val CATALOG = stringPreferencesKey("catalog_json")
    val CATALOG_AT = longPreferencesKey("catalog_synced_at")
  }
}
