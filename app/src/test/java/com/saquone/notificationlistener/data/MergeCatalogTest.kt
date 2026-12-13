package com.saquone.notificationlistener.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Regresi untuk bug nyata: server difokuskan ke satu gateway (DANA), lalu tombol
 * "Update Parser & Simpan ke Room" menghapus 11 gateway lain dari Room — daftar aplikasi di tab
 * Aplikasi jadi kosong, switch yang tadinya aktif hilang, dan notifikasi pending milik package itu
 * ikut dipurgi. Pesannya "berhasil", jadi tidak ada petunjuk apa pun bahwa data lokal yang hilang.
 *
 * Aturannya sekarang: katalog bawaan APK adalah batas bawah; server hanya menambah/menimpa.
 */
class MergeCatalogTest {

  private fun gateway(key: String, label: String = key, verified: Boolean = false) =
    GatewayDto(
      key = key,
      label = label,
      packages = listOf("pkg.$key"),
      patterns = listOf("(?i)$key"),
      verified = verified,
    )

  @Test
  fun `katalog server yang lebih pendek tidak menghapus gateway bawaan`() {
    val baseline = listOf(gateway("mitra-bukalapak"), gateway("dana"), gateway("gopay"))
    val remote = listOf(gateway("dana"))

    val merged = mergeCatalog(baseline, remote)

    assertEquals(listOf("mitra-bukalapak", "dana", "gopay"), merged.map { it.key })
  }

  @Test
  fun `entri server menimpa entri bawaan dengan key yang sama`() {
    val baseline = listOf(gateway("dana", label = "DANA lama", verified = false))
    val remote = listOf(gateway("dana", label = "DANA Bisnis", verified = true))

    val merged = mergeCatalog(baseline, remote)

    assertEquals(1, merged.size)
    assertEquals("DANA Bisnis", merged[0].label)
    assertEquals(true, merged[0].verified)
  }

  @Test
  fun `gateway baru dari server ikut ditambahkan`() {
    val baseline = listOf(gateway("dana"))
    val remote = listOf(gateway("dana"), gateway("baru"))

    val merged = mergeCatalog(baseline, remote)

    assertEquals(listOf("dana", "baru"), merged.map { it.key })
  }

  @Test
  fun `key ganda di katalog server tidak menghasilkan baris ganda`() {
    val remote = listOf(gateway("dana", label = "pertama"), gateway("dana", label = "kedua"))

    val merged = mergeCatalog(emptyList(), remote)

    assertEquals(1, merged.size)
    assertEquals("kedua", merged[0].label)
  }
}
