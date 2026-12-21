package com.saquone.notificationlistener.data

import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Kontrak publik aplikasi ini — mengubahnya memecahkan integrasi orang lain. */
@Serializable
data class EventPayload(
  val package_name: String,
  val title: String,
  val text: String,
  val posted_at: Long,
  val tx_id: String? = null,
)

/** Jawaban `POST /notification` di qris-server. */
@Serializable
data class NotificationResult(
  val matched: Boolean = false,
  val amount: Long? = null,
  val verified: Boolean = false,
  val charge_id: Long? = null,
)

/** Ringkasan satu kali proses [Outbox.flush], dipakai pemanggil untuk memutuskan perlu retry atau tidak. */
data class FlushReport(
  val sent: Int = 0,
  val failed: Int = 0,
  val skippedNotConfigured: Boolean = false,
) {
  val hasFailures: Boolean
    get() = failed > 0
}

/**
 * Notifikasi selalu masuk Room dulu ([enqueue], tanpa jaringan); pengiriman ([flush]) operasi
 * terpisah yang bisa dipanggil langsung oleh listener maupun oleh WorkManager. Offline atau proses
 * mati di tengah = tidak ada yang hilang.
 */
class Outbox internal constructor(
  private val dao: EventDao,
  private val endpointProvider: suspend () -> Endpoint,
  private val poster: (Endpoint, Event) -> Pair<Int, String>,
) {

  constructor(dao: EventDao, settings: Settings) : this(
    dao = dao,
    endpointProvider = settings::endpointNow,
    poster = Companion::postHttp,
  )

  /** Mencegah dua jalur flush (langsung dari listener + WorkManager / pull-to-refresh) mengirim dobel. */
  private val flushMutex = Mutex()

  suspend fun enqueue(
    pkg: String,
    title: String,
    text: String,
    postedAt: Long,
    amount: Long?,
    txId: String? = null,
  ) {
    dao.insert(Event(pkg = pkg, title = title, text = text, postedAt = postedAt, txId = txId, amount = amount))
  }

  /**
   * Kuras seluruh antrean pending/failed dalam satu kunci [flushMutex].
   *
   * Melakukan loop ulang sampai tidak ada baris baru yang belum dicoba dalam siklus ini, supaya
   * notifikasi yang baru masuk saat HTTP POST sebelumnya sedang berjalan ikut langsung terkirim
   * (menutup race condition `ExistingWorkPolicy.KEEP`). Baris yang gagal dicatat di [attempted]
   * agar tidak mengulang tanpa henti di satu siklus yang sama.
   */
  suspend fun flush(): FlushReport =
    flushMutex.withLock {
      val endpoint = endpointProvider()
      if (!endpoint.isConfigured) return FlushReport(skippedNotConfigured = true)
      val attempted = HashSet<Long>()
      var sent = 0
      var failed = 0
      while (true) {
        val batch = dao.pending().filter { it.id !in attempted }
        if (batch.isEmpty()) break
        for (e in batch) {
          attempted.add(e.id)
          try {
            val (code, body) = poster(endpoint, e)
            if (code !in 200..299) {
              dao.markFailed(e.id, "HTTP $code")
              failed++
              continue
            }
            // Server yang berwenang memutuskan verifikasi; jawabannya disimpan untuk ditampilkan.
            val res = runCatching { json.decodeFromString<NotificationResult>(body) }.getOrNull()
            dao.markSent(e.id, res?.verified == true, res?.charge_id)
            sent++
          } catch (ex: IOException) {
            dao.markFailed(e.id, ex.message ?: "gagal terhubung")
            failed++
          }
        }
      }
      dao.purgeSent(System.currentTimeMillis() - PURGE_AFTER_MILLIS)
      FlushReport(sent = sent, failed = failed)
    }

  suspend fun sendTest(endpoint: Endpoint): Result<Int> = runCatching {
    postCode(
      endpoint,
      Event(
        pkg = "com.saquone.notificationlistener",
        title = "Tes koneksi",
        text = "Notifikasi contoh.",
        postedAt = System.currentTimeMillis(),
      ),
    )
  }

  private fun postCode(endpoint: Endpoint, e: Event): Int = poster(endpoint, e).first

  companion object {
    /** Cocok dengan `webhook.Verify` di github.com/saquone/qris. */
    const val SIGNATURE_HEADER = "X-Signature"

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private const val PURGE_AFTER_MILLIS = 7L * 24 * 3600 * 1000

    private val http: OkHttpClient =
      OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    private val json = Json {
      encodeDefaults = true
      ignoreUnknownKeys = true
    }

    private fun postHttp(endpoint: Endpoint, e: Event): Pair<Int, String> {
      val body =
        json.encodeToString(
          EventPayload(
            package_name = e.pkg,
            title = e.title,
            text = e.text,
            posted_at = e.postedAt,
            tx_id = e.txId,
          )
        )
      val request =
        Request.Builder()
          .url(endpoint.url)
          .post(body.toRequestBody(JSON_MEDIA_TYPE))
          .apply { if (endpoint.secret.isNotBlank()) header(SIGNATURE_HEADER, sign(endpoint.secret, body)) }
          .build()
      return http.newCall(request).execute().use { it.code to it.body.string() }
    }

    fun sign(secret: String, body: String): String {
      val mac = Mac.getInstance("HmacSHA256")
      mac.init(SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
      return mac.doFinal(body.toByteArray()).joinToString("") { "%02x".format(it) }
    }
  }
}
