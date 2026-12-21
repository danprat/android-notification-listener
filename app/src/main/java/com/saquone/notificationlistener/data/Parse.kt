package com.saquone.notificationlistener.data

/**
 * Nominal dari teks notifikasi.
 *
 * Pola dicoba berurutan; grup 1 adalah nominalnya. Nominal <= 0 ditolak, pola malformed dilewati —
 * katalog datang dari jaringan dan listener tidak boleh crash karenanya.
 *
 * Catatan: Go memakai RE2, Kotlin memakai regex Java, jadi pola dengan lookahead bisa cocok di
 * sini tapi ditolak server.
 */
fun parseAmount(patterns: List<String>, text: String): Long? {
  for (pattern in patterns) {
    val amount =
      runCatching { Regex(pattern).find(text)?.groupValues?.getOrNull(1)?.toRupiah() }.getOrNull()
    if (amount != null && amount > 0) return amount
  }
  return null
}

/** Extract the merchant transaction identifier when the notification exposes one. */
fun parseTransactionId(packageName: String, text: String): String? {
  if (packageName != "com.bukalapak.mitra") return null
  // ID Mitra berbentuk INV-GR-<kode>. Segmen boleh mengandung '-' (mis. INV-GR-0006-3VTZ9),
  // tapi tidak boleh diakhiri '-', jadi pola dipecah per segmen alih-alih memakai karakter kelas.
  return Regex("\\b(INV-GR-[A-Z0-9]+(?:-[A-Z0-9]+)*)\\b", RegexOption.IGNORE_CASE)
    .find(text)
    ?.groupValues
    ?.getOrNull(1)
    ?.uppercase()
}

/**
 * "1.426" -> 1426, "1.250.000" -> 1250000, "1.426,00" -> 1426.
 *
 * Sebelumnya seluruh `.` dan `,` dibuang tanpa pandang bulu, sehingga `Rp1.426,00` (format baku
 * Indonesia: titik = ribuan, koma = desimal) terbaca **142600** — seratus kali lipat. Nominal
 * sen itu tidak akan pernah cocok dengan tagihan mana pun, jadi pembayaran sah akan ditolak
 * selamanya tanpa error apa pun.
 *
 * Aturan: koma hanya diperlakukan sebagai pemisah desimal kalau di belakangnya ada 1-2 digit
 * (bagian sen). Kalau 3 digit atau lebih, koma itu pemisah ribuan gaya Inggris dan ikut dibuang.
 * Titik selalu pemisah ribuan — tidak ada rupiah yang ditulis dengan titik desimal.
 */
internal fun String.toRupiah(): Long? {
  val trimmed = trim()
  if (trimmed.isEmpty()) return null
  val comma = trimmed.lastIndexOf(',')
  val integerPart =
    if (comma >= 0) {
      val fraction = trimmed.substring(comma + 1)
      // 1-2 digit di belakang koma = sen; 3+ digit = pemisah ribuan (mis. "1,426").
      if (fraction.length in 1..2 && fraction.all { it.isDigit() }) trimmed.substring(0, comma) else trimmed
    } else {
      trimmed
    }
  return integerPart.filter { it.isDigit() }.toLongOrNull()
}
