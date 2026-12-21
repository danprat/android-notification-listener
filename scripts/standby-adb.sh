#!/usr/bin/env bash
# Atur atau cek mode siaga anti-Deep-Doze pada HP kasir/pembayaran lewat ADB.
#
# Kenapa skrip ini ada:
#   Mitra Bukalapak mengirim push pembayaran dengan FCM priority=NORMAL (bukan HIGH).
#   Di HP seperti Realme/ColorOS, OS masuk Deep Doze hanya ~3 menit setelah layar mati,
#   lalu Google Play Services mengirim "enter doze bit" ke mtalk.google.com sehingga server
#   FCM Google menahan notifikasi sampai HP keluar Doze.
#
#   `dumpsys deviceidle disable` (non-root) mematikan Deep/Light Doze sehingga layar bisa
#   tetap mati total sementara push priority=NORMAL tetap turun dalam hitungan milidetik.
#   Pengaturan ini reset jika HP di-restart — cukup jalankan ulang skrip ini.
#
# Pakai:
#   ./scripts/standby-adb.sh                   # matikan Doze + pastikan izin listener + cek status
#   ./scripts/standby-adb.sh --status          # hanya cek status (tanpa mengubah apa pun)
#   ./scripts/standby-adb.sh --restore-doze    # aktifkan kembali Doze normal
#   SERIAL=192.168.18.47:39585 ./scripts/standby-adb.sh
set -uo pipefail

ADB="${ADB:-$(command -v adb || echo "$HOME/Library/Android/sdk/platform-tools/adb")}"
MODE="disable"
SERIAL="${SERIAL:-}"

while [[ $# -gt 0 ]]; do
  case "$1" in
    --status) MODE="status"; shift ;;
    --restore-doze) MODE="restore"; shift ;;
    -s) SERIAL="${2:-}"; shift 2 ;;
    -h|--help)
      sed -n '2,19p' "$0"
      exit 0
      ;;
    *) echo "Argumen tidak dikenal: $1" >&2; exit 1 ;;
  esac
done

command -v "$ADB" >/dev/null || { echo "adb tidak ditemukan di $ADB (set ADB=/path/ke/adb)" >&2; exit 1; }

if [[ -z "$SERIAL" ]]; then
  mapfile_devices=()
  while IFS= read -r line; do
    [[ -n "$line" ]] && mapfile_devices+=("$line")
  done < <("$ADB" devices | awk 'NR>1 && $2=="device" {print $1}')

  if [[ ${#mapfile_devices[@]} -eq 0 ]]; then
    echo "Tidak ada perangkat ADB yang terhubung." >&2
    echo "Cek layanan Wi-Fi ADB dengan: $ADB mdns services" >&2
    exit 1
  elif [[ ${#mapfile_devices[@]} -gt 1 ]]; then
    echo "Lebih dari satu perangkat terhubung. Pilih dengan SERIAL=<id> atau -s <id>:" >&2
    printf '  - %s\n' "${mapfile_devices[@]}" >&2
    exit 1
  fi
  SERIAL="${mapfile_devices[0]}"
fi

adb_s() { "$ADB" -s "$SERIAL" "$@"; }

echo "=== Perangkat: $SERIAL ==="
echo "Model   : $(adb_s shell getprop ro.product.model | tr -d '\r')"
echo "Android : $(adb_s shell getprop ro.build.version.release | tr -d '\r')"

case "$MODE" in
  disable)
    echo
    echo "=== Mematikan Doze (Deep & Light Idle) ==="
    adb_s shell dumpsys deviceidle disable
    adb_s shell cmd notification allow_listener \
      com.saquone.notificationlistener/com.saquone.notificationlistener.service.SaquoneNotificationListener
    ;;
  restore)
    echo
    echo "=== Mengaktifkan kembali Doze normal ==="
    adb_s shell dumpsys deviceidle enable
    ;;
  status) ;;
esac

echo
echo "=== Status Doze & Layar ==="
adb_s shell dumpsys deviceidle | grep -E "mState=|mLightState=|mDeepEnabled=|mLightEnabled=|mScreenOn=|mCharging=" || true

echo
echo "=== Listener, Mode Siaga & Locks ==="
adb_s shell dumpsys activity services com.saquone.notificationlistener | grep -E "ServiceRecord|isForeground" || true
adb_s shell dumpsys power | grep "Saquone:KeepAliveCpu" | tail -3 || echo "(belum ada WakeLock Saquone)"
adb_s shell dumpsys wifi | grep -E "WifiLock\{Saquone|mWifiInfo SSID:" | head -3 || true

if command -v sqlite3 >/dev/null; then
  echo
  echo "=== 5 Event Terakhir di Outbox ==="
  tmpdb="$(mktemp)"
  trap 'rm -f "$tmpdb" "$tmpdb-wal" "$tmpdb-shm"' EXIT
  if adb_s shell "run-as com.saquone.notificationlistener cat databases/listener.db" > "$tmpdb" 2>/dev/null; then
    adb_s shell "run-as com.saquone.notificationlistener cat databases/listener.db-wal" > "$tmpdb-wal" 2>/dev/null || true
    adb_s shell "run-as com.saquone.notificationlistener cat databases/listener.db-shm" > "$tmpdb-shm" 2>/dev/null || true
    sqlite3 -header -column "$tmpdb" \
      "select id, status, amount, verified, chargeId, datetime(postedAt/1000,'unixepoch','localtime') as waktu, substr(text,1,42) as text from event order by id desc limit 5;" || true
  fi
fi
