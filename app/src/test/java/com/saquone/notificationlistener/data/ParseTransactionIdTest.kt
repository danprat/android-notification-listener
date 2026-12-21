package com.saquone.notificationlistener.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ParseTransactionIdTest {
  @Test
  fun `extracts Mitra Bukalapak transaction ID`() {
    assertEquals(
      "INV-GR-00063VTZ9",
      parseTransactionId(
        "com.bukalapak.mitra",
        "Pembayaran transaksi INV-GR-00063VTZ9 sebesar Rp1.896 berhasil diproses.",
      ),
    )
  }

  @Test
  fun `normalizes transaction ID to uppercase`() {
    assertEquals("INV-GR-ABC123", parseTransactionId("com.bukalapak.mitra", "inv-gr-abc123 sebesar Rp1.000"))
  }

  @Test
  fun `keeps inner hyphens and never a trailing one`() {
    // Regresi: pola karakter-kelas `[A-Z0-9]+` memotong INV-GR-0006-3VTZ9 menjadi INV-GR-0006,
    // sehingga dua transaksi berbeda bisa menyusut jadi satu tx_id yang sama.
    assertEquals("INV-GR-0006-3VTZ9", parseTransactionId("com.bukalapak.mitra", "transaksi INV-GR-0006-3VTZ9 sebesar Rp1.000"))
    assertEquals("INV-GR-00063VTZ9", parseTransactionId("com.bukalapak.mitra", "transaksi INV-GR-00063VTZ9- sebesar Rp1.000"))
  }

  @Test
  fun `does not extract IDs from another package`() {
    assertNull(parseTransactionId("id.dana", "Pembayaran transaksi INV-GR-00063VTZ9 sebesar Rp1.896"))
  }

  @Test
  fun `returns null when notification has no transaction ID`() {
    assertNull(parseTransactionId("com.bukalapak.mitra", "Promo saldo Rp500.000 hari ini"))
  }
}
