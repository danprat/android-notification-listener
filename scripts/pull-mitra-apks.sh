#!/usr/bin/env bash
# Ambil seluruh split APK com.bukalapak.mitra dari perangkat fisik yang terhubung
# via adb, untuk dipasang ke container redroid (Gate 3).
#
# Pemakaian:
#   ./scripts/pull-mitra-apks.sh            # pakai device adb default
#   ./scripts/pull-mitra-apks.sh -t 43      # pilih transport tertentu
#
# Catatan: app ini HANYA punya ABI arm64-v8a (split_config.arm64_v8a.apk).
# Memasangnya di redroid x86_64 akan gagal atau crash saat libsigner.so dipanggil.
set -euo pipefail

ADB_ARGS=()
if [ "${1:-}" = "-t" ]; then ADB_ARGS=(-t "$2"); fi
out="deploy/redroid/apks"
mkdir -p "$out"

mapfile -t paths < <(adb "${ADB_ARGS[@]}" shell pm path com.bukalapak.mitra | tr -d '\r' | sed 's/^package://')
if [ "${#paths[@]}" -eq 0 ]; then
  echo "com.bukalapak.mitra tidak terpasang di perangkat adb yang dipilih." >&2
  exit 1
fi

echo "Ditemukan ${#paths[@]} APK:"
for p in "${paths[@]}"; do
  name=$(basename "$p")
  adb "${ADB_ARGS[@]}" pull "$p" "$out/$name" >/dev/null
  printf '  %-40s %s\n' "$name" "$(du -h "$out/$name" | cut -f1)"
done

echo
echo "ABI yang dibutuhkan perangkat tujuan:"
for f in "$out"/*.apk; do
  case "$f" in *split_config.*_v8a.apk|*split_config.armeabi*) basename "$f" ;; esac
done

echo
echo "Pasang di container (urutan penting — semua split harus satu perintah):"
echo "  adb connect 127.0.0.1:5555"
echo "  adb install-multiple $out/*.apk"
