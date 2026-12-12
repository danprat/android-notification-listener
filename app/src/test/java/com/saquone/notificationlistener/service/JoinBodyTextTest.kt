package com.saquone.notificationlistener.service

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Kasus diambil dari notifikasi Mitra Bukalapak sungguhan (lihat scripts/recon-mitra.sh):
 * aplikasi itu mengisi EXTRA_TEXT dan EXTRA_BIG_TEXT dengan string yang identik, sehingga
 * penggabungan naif menghasilkan teks dobel di payload webhook.
 */
class JoinBodyTextTest {

  @Test
  fun `bigText identik dengan text tidak diduplikasi`() {
    val body = "Pembayaran transaksi INV-GR-00061CRKZ sebesar Rp1 berhasil diproses. Klik buat cek saldo kamu"
    assertEquals(body, joinBodyText(body, body))
  }

  @Test
  fun `bigText lebih panjang dari text dipakai apa adanya`() {
    val short = "Pembayaran transaksi INV-GR-00061CRKZ sebesar Rp1…"
    val full = "Pembayaran transaksi INV-GR-00061CRKZ sebesar Rp1 berhasil diproses. Klik buat cek saldo kamu"
    assertEquals(full, joinBodyText(short, full))
  }

  @Test
  fun `text lebih panjang dari bigText dipakai apa adanya`() {
    val full = "Pembayaran transaksi INV-GR-00061CRKZ sebesar Rp1 berhasil diproses"
    val short = "Pembayaran transaksi"
    assertEquals(full, joinBodyText(full, short))
  }

  @Test
  fun `teks berbeda digabung dengan spasi`() {
    assertEquals("Baris satu Baris dua", joinBodyText("Baris satu", "Baris dua"))
  }

  @Test
  fun `null dan kosong ditangani`() {
    assertEquals("", joinBodyText(null, null))
    assertEquals("isi", joinBodyText("isi", null))
    assertEquals("isi", joinBodyText(null, "isi"))
    assertEquals("isi", joinBodyText("  isi  ", "   "))
  }

  @Test
  fun `spasi berlebih dirapikan`() {
    assertEquals("isi", joinBodyText(" isi ", " isi "))
  }
}
