package com.saquone.notificationlistener.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Teks uji diambil dari notifikasi Mitra Bukalapak sungguhan plus varian format nominal yang
 * lazim dipakai aplikasi bank/merchant Indonesia.
 */
class ParseAmountTest {

  private val polaBukalapak = listOf("(?i)sebesar\\s+Rp\\s?([0-9.,]+)")

  @Test
  fun `nominal tanpa pemisah`() {
    assertEquals(1L, parseAmount(polaBukalapak, "Pembayaran transaksi INV-GR-00061CRKZ sebesar Rp1 berhasil diproses"))
    assertEquals(500L, parseAmount(polaBukalapak, "sebesar Rp500"))
  }

  @Test
  fun `titik sebagai pemisah ribuan`() {
    assertEquals(1426L, parseAmount(polaBukalapak, "sebesar Rp1.426"))
    assertEquals(50137L, parseAmount(polaBukalapak, "sebesar Rp50.137"))
    assertEquals(1250000L, parseAmount(polaBukalapak, "sebesar Rp1.250.000"))
  }

  @Test
  fun `koma sen dibuang bukan dihitung`() {
    // Regresi: dulu "Rp1.426,00" terbaca 142600 (seratus kali lipat).
    assertEquals(1426L, parseAmount(polaBukalapak, "sebesar Rp1.426,00"))
    assertEquals(1250000L, parseAmount(polaBukalapak, "sebesar Rp1.250.000,00"))
    assertEquals(1L, parseAmount(polaBukalapak, "sebesar Rp1,00"))
  }

  @Test
  fun `koma tiga digit diperlakukan pemisah ribuan`() {
    assertEquals(1426L, parseAmount(polaBukalapak, "sebesar Rp1,426"))
  }

  @Test
  fun `promo tidak menghasilkan nominal`() {
    // Regresi: pola lebar "(?i)Rp\s?([0-9.,]+)" menangkap Rp500.000 dari notifikasi campaign
    // dan melaporkannya sebagai pembayaran.
    assertNull(parseAmount(polaBukalapak, "Liga PDAM masih panas! Kejar poin dan rebut kesempatan raih saldo Rp500.000!"))
    assertNull(parseAmount(polaBukalapak, "Posisi Juragan Sudah Aman?"))
  }

  @Test
  fun `pola dicoba berurutan sampai ada yang cocok`() {
    val patterns = listOf("(?i)tidak-akan-cocok\\s+Rp\\s?([0-9.,]+)", "(?i)sebesar\\s+Rp\\s?([0-9.,]+)")
    assertEquals(1426L, parseAmount(patterns, "sebesar Rp1.426"))
  }

  @Test
  fun `pola malformed dilewati tanpa crash`() {
    val patterns = listOf("([0-9", "(?i)sebesar\\s+Rp\\s?([0-9.,]+)")
    assertEquals(1426L, parseAmount(patterns, "sebesar Rp1.426"))
  }

  @Test
  fun `nominal nol dan teks kosong ditolak`() {
    assertNull(parseAmount(polaBukalapak, "sebesar Rp0"))
    assertNull(parseAmount(polaBukalapak, ""))
    assertNull(parseAmount(emptyList(), "sebesar Rp1.426"))
  }
}
