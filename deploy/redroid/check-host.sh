#!/usr/bin/env bash
# Gate 0: verifikasi host VPS layak untuk redroid (ARM64 + binder + docker).
# Jalankan DI VPS. Tidak mengubah apa pun kecuali paket yang disebut di README.
set -uo pipefail

ok=0; fail=0
chk() { # chk "label" "perintah-yang-menghasilkan-0-kalau-lulus"
  local label=$1; shift
  if "$@" >/dev/null 2>&1; then printf '  [ OK ] %s\n' "$label"; ok=$((ok+1));
  else printf '  [FAIL] %s\n' "$label"; fail=$((fail+1)); fi
}

echo "== Arsitektur & kernel =="
echo "  arch   : $(uname -m)"
echo "  kernel : $(uname -r)"
[ "$(uname -m)" = "aarch64" ] \
  && { echo "  [ OK ] host ARM64"; ok=$((ok+1)); } \
  || { echo "  [FAIL] host bukan ARM64 — APK Mitra hanya punya arm64-v8a (libsigner.so)"; fail=$((fail+1)); }

echo "== Modul binder (wajib untuk redroid) =="
if lsmod | grep -q '^binder_linux'; then
  echo "  [ OK ] binder_linux sudah dimuat"
  ok=$((ok+1))
elif modprobe binder_linux devices="binder,hwbinder,vndbinder" 2>/dev/null; then
  echo "  [ OK ] binder_linux dimuat sekarang"
  ok=$((ok+1))
else
  echo "  [FAIL] binder_linux tidak tersedia — coba: apt install linux-modules-extra-$(uname -r)"
  fail=$((fail+1))
fi

echo "== Docker =="
chk "docker terpasang" command -v docker
chk "daemon docker berjalan" docker info

echo "== Sumber daya =="
ram=$(awk '/MemTotal/{printf "%d", $2/1024/1024}' /proc/meminfo)
echo "  RAM    : ${ram} GB"
[ "$ram" -ge 4 ] && { echo "  [ OK ] RAM >= 4 GB"; ok=$((ok+1)); } \
                 || { echo "  [WARN] RAM < 4 GB, Android 13 akan swap berat"; }
avail=$(df -BG --output=avail /var/lib/docker 2>/dev/null | tail -1 | tr -dc '0-9')
echo "  disk   : ${avail:-?} GB tersedia di /var/lib/docker"
[ "${avail:-0}" -ge 20 ] && { echo "  [ OK ] disk >= 20 GB"; ok=$((ok+1)); } \
                        || { echo "  [FAIL] disk < 20 GB"; fail=$((fail+1)); }

echo
echo "Hasil: ${ok} lulus, ${fail} gagal."
[ "$fail" -eq 0 ] || exit 1
echo "Gate 0 lulus — lanjut ke Gate 1 (docker compose up -d)."
