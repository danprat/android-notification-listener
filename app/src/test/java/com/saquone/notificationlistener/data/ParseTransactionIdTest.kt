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
  fun `does not extract IDs from another package`() {
    assertNull(parseTransactionId("id.dana", "Pembayaran transaksi INV-GR-00063VTZ9 sebesar Rp1.896"))
  }

  @Test
  fun `returns null when notification has no transaction ID`() {
    assertNull(parseTransactionId("com.bukalapak.mitra", "Promo saldo Rp500.000 hari ini"))
  }
}
