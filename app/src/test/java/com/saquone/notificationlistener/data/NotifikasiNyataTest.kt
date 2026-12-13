package com.saquone.notificationlistener.data

import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Uji terhadap teks notifikasi **nyata**, memakai pola dari katalog yang benar-benar dikirim ke
 * APK (`src/main/assets/gateways.json`) — bukan pola salinan di dalam test.
 *
 * Alasannya: `ParseAmountTest` menguji `parseAmount()` dengan pola yang ditulis ulang di test,
 * sehingga pola yang benar-benar dibundel bisa menyimpang tanpa ada yang gagal. Test ini menutup
 * celah itu, dan memakai fixture yang sama dengan uji Worker Cloudflare
 * (`cloudflare/test/fixtures/notifikasi-nyata.json`) supaya parser APK dan server tidak berbeda
 * pendapat soal teks yang sama.
 *
 * Kasus `mitra-1688-lunas` adalah pembayaran sungguhan pada 13 Des 2026 yang melunasi charge #4.
 */
class NotifikasiNyataTest {

  @Serializable
  private data class Case(
    val id: String,
    val package_name: String,
    val gateway: String? = null,
    val title: String = "",
    val text: String,
    val amount: Long? = null,
    val note: String = "",
  )

  @Serializable
  private data class Gateway(val key: String, val label: String, val packages: List<String>, val patterns: List<String>)

  private val json = Json { ignoreUnknownKeys = true }

  /** Gradle menjalankan unit test dengan working directory = direktori modul (`app/`). */
  private val assetsFile: File by lazy {
    listOf(File("src/main/assets/gateways.json"), File("app/src/main/assets/gateways.json"))
      .firstOrNull { it.exists() }
      ?: error("assets/gateways.json tidak ditemukan; cwd=${File(".").absolutePath}")
  }

  private val gateways: List<Gateway> by lazy { json.decodeFromString(assetsFile.readText()) }

  private val cases: List<Case> by lazy {
    val stream = javaClass.getResourceAsStream("/notifikasi-nyata.json") ?: error("fixture tidak ada di classpath")
    json.decodeFromString(stream.bufferedReader().use { it.readText() })
  }

  @Test
  fun `fixture memakai pola dari katalog bawaan APK`() {
    assertTrue("katalog bawaan kosong", gateways.isNotEmpty())
    // Kalau key di fixture tidak ada di katalog, test di bawah akan lulus secara menyesatkan
    // (tidak ada pola -> tidak ada nominal). Pastikan gateway-nya benar-benar terdaftar.
    val keys = gateways.map { it.key }.toSet()
    for (c in cases) {
      if (c.gateway != null) assertTrue("${c.id}: gateway ${c.gateway} tidak ada di katalog", c.gateway in keys)
    }
  }

  @Test
  fun `tiap teks nyata menghasilkan nominal yang diharapkan`() {
    for (c in cases) {
      val gateway = gateways.firstOrNull { c.package_name in it.packages }
      assertEquals("${c.id}: gateway pemilik package", c.gateway, gateway?.key)
      val patterns = gateway?.patterns ?: emptyList()
      val amount = parseAmount(patterns, "${c.title} ${c.text}")
      assertEquals("${c.id}: ${c.note}", c.amount, amount)
    }
  }

  @Test
  fun `promo Mitra tidak menghasilkan nominal`() {
    val promo = cases.first { it.id == "mitra-promo-campaign" }
    val gateway = gateways.first { it.key == "mitra-bukalapak" }
    assertNull(parseAmount(gateway.patterns, "${promo.title} ${promo.text}"))
  }
}
