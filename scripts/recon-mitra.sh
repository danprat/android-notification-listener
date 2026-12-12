#!/usr/bin/env bash
# Recon notifikasi Mitra Bukalapak lewat ADB.
#
# Tujuan: sebelum menulis pola regex di katalog gateway, buktikan dulu TIGA hal:
#   1. package name persisnya
#   2. apakah nominal ADA di extras (EXTRA_TITLE / EXTRA_TEXT / EXTRA_BIG_TEXT) — tiga kolom
#      yang dibaca SaquoneNotificationListener; kalau teksnya cuma ada di RemoteViews custom,
#      listener tidak akan pernah bisa mem-parse-nya
#   3. channel + postTime, untuk dedup (unique index pkg+text+postedAt)
#
# Pakai:
#   ./scripts/recon-mitra.sh            # snapshot notifikasi yang ada di shade sekarang
#   ./scripts/recon-mitra.sh --watch    # streaming: nyalakan dulu, lalu bayar QRIS
set -uo pipefail

ADB="${ADB:-$HOME/Library/Android/sdk/platform-tools/adb}"
PATTERN="${PATTERN:-bukalapak}"

command -v "$ADB" >/dev/null || { echo "adb tidak ada di $ADB (set ADB=/path/ke/adb)"; exit 1; }

if ! "$ADB" get-state >/dev/null 2>&1; then
  echo "Tidak ada device. Sambungkan HP via USB, aktifkan Opsi Pengembang > USB debugging,"
  echo "lalu setujui dialog 'Allow USB debugging' di HP. Cek dengan: adb devices"
  exit 1
fi

echo "=== device ==="
"$ADB" shell getprop ro.product.model
"$ADB" shell getprop ro.build.version.release

echo
echo "=== paket bukalapak terpasang ==="
"$ADB" shell pm list packages 2>/dev/null | grep -i "$PATTERN" || echo "(tidak ada paket cocok — aplikasinya belum terpasang di HP ini)"

echo
echo "=== channel notifikasi aplikasi ==="
"$ADB" shell dumpsys notification --noredact 2>/dev/null \
  | grep -i "$PATTERN" | grep -i "channel\|importance" | head -20

if [[ "${1:-}" == "--watch" ]]; then
  echo
  echo "=== mode watch: bayar QRIS sekarang di HP, Ctrl-C kalau sudah dapat ==="
  # Simpan semua notifikasi yang lewat. dumpsys tidak punya mode streaming, jadi poll cepat
  # + dedup baris. Cukup untuk menangkap teks; bukan untuk produksi (lihat catatan di README).
  seen="$(mktemp)"
  trap 'rm -f "$seen"' EXIT
  while true; do
    "$ADB" shell dumpsys notification --noredact 2>/dev/null \
      | grep -i -A40 "$PATTERN" \
      | grep -Ei "pkg=|android\.title|android\.text|android\.bigText|when=|channel" \
      | while IFS= read -r line; do
          if ! grep -qxF -- "$line" "$seen"; then
            printf '%s\n' "$line"
            printf '%s\n' "$line" >> "$seen"
          fi
        done
    sleep 0.4
  done
else
  echo
  echo "=== isi notifikasi bukalapak yang ada di shade ==="
  "$ADB" shell dumpsys notification --noredact 2>/dev/null \
    | grep -i -B4 -A40 "$PATTERN" \
    | grep -Ei "pkg=|android\.title|android\.text|android\.bigText|when=|channel|tickerText" \
    | head -60
  echo
  echo "Kalau kosong: belum ada notifikasi bukalapak di shade."
  echo "Jalankan ulang dengan --watch, lalu terima satu pembayaran QRIS nyata."
fi
