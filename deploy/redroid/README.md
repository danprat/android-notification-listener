# Redroid di VPS — Mitra Bukalapak 24/7

Rencana deploy untuk menjalankan app Mitra Bukalapak di container Android pada VPS,
sehingga pipeline notifikasi tetap hidup tanpa HP kasir.

> **Status dokumen:** rencana bertahap dengan *gate*. Setiap gate punya kriteria
> lulus/gagal. **Jangan lanjut ke gate berikutnya kalau gate sebelumnya gagal** —
> kegagalan paling mahal di sini adalah akun merchant yang terlanjur dibekukan,
> bukan waktu setup.

---

## Fakta yang sudah diverifikasi dari APK v2.83.0 (bukan asumsi)

| Item | Hasil | Konsekuensi |
|---|---|---|
| Play Integrity API | tidak ada | tidak ada verdict attestation saat login |
| Firebase App Check | tidak ada | — |
| SafetyNet / RootBeer / FingerprintJS | tidak ada | tidak ada pengecek root/emulator yang terdeteksi |
| Native lib | hanya `libdatastore_shared_counter.so` + `libsigner.so` | — |
| ABI | **hanya `arm64-v8a`** | **VPS wajib ARM64** |
| Payload notifikasi | `Pembayaran transaksi INV-GR-… sebesar Rp… berhasil diproses` | ID transaksi + nominal tersedia tanpa buka app |

`libsigner.so` berukuran 1.1 MB dan ter-obfuscate (tidak ada string terbaca). Nama dan
ukurannya mengarah ke library signing/anti-tamper yang dipanggil saat login atau
transaksi — itulah alasan host x86_64 ditolak, dan alasan Gate 4 (login) adalah gate
paling kritis.

---

## Gate 0 — Prasyarat host

```bash
# 1. Arsitektur HARUS ARM64
uname -m                 # harus aarch64
# 2. Modul binder (wajib untuk redroid)
sudo apt install -y linux-modules-extra-$(uname -r)
sudo modprobe binder_linux devices="binder,hwbinder,vndbinder"
lsmod | grep binder      # harus muncul
# 3. Docker
docker --version && docker info >/dev/null && echo docker-ok
# 4. Sumber daya minimum
free -g | awk 'NR==2{print "RAM GB:", $2}'; df -h /var/lib/docker | tail -1
```

| Kriteria | Minimum | Nyaman |
|---|---|---|
| Arsitektur | aarch64 | aarch64 |
| RAM | 4 GB | 8 GB |
| Disk | 20 GB | 40 GB (Android data tumbuh) |
| vCPU | 2 | 4 |

**Gagal di sini artinya:** pakai VPS ARM lain. Jangan coba x86_64 + translasi ARM
untuk app ini — `libsigner.so` adalah jalur kritis.

---

## Gate 1 — Container Android hidup

```bash
export REDROID_TAG=...   # dari: docker manifest inspect redroid/redroid:13.0.0-latest | grep architecture
docker compose up -d
docker logs -f mitra-android     # tunggu sampai boot selesai (~60-120 detik)
adb connect 127.0.0.1:5555
adb devices                      # harus "device", bukan "offline"
adb shell getprop ro.product.cpu.abi   # harus arm64-v8a
adb shell getprop sys.boot_completed   # harus 1
```

Uji visual (tanpa perlu GUI di VPS):

```bash
adb exec-out screencap -p > /tmp/screen.png
```

**Lulus bila:** `adb devices` → `device`, `sys.boot_completed=1`, screencap menghasilkan PNG.

---

## Gate 2 — Google Play Services (WAJIB, bukan opsional)

Tanpa GMS tidak ada FCM, dan tanpa FCM **tidak ada notifikasi pembayaran sama sekali** —
app Mitra tidak akan pernah tahu ada transaksi masuk.

Image redroid resmi tidak menyertakan GApps. Gunakan skrip komunitas
[`ayasa520/redroid-script`](https://github.com/ayasa520/redroid-script) (baca dulu isi
skripnya sebelum dijalankan — ia mem-patch image dan menambah GApps/Magisk).

Verifikasi:

```bash
adb shell pm list packages | grep -c "com.google.android.gms"    # > 0
adb shell pm list packages | grep -c "com.android.vending"       # > 0
adb shell settings get global device_provisioned                 # 1
```

**Lulus bila:** GMS + Play Store terpasang dan proses `com.google.android.gms` berjalan
(`adb shell ps -A | grep gms`).

**Kalau gagal:** jangan lanjut. Tanpa GMS, app Mitra tidak menerima push, sehingga
container ini hanya jadi Android kosong yang tidak berguna.

---

## Gate 3 — App Mitra terpasang dan bisa dibuka

APK sudah diambil dari perangkat fisik (7 file: base + split). Salin ke VPS lalu:

```bash
adb install-multiple \
  base.apk \
  split_config.arm64_v8a.apk \
  split_config.in.apk \
  split_config.xxhdpi.apk \
  split_dfm_2.apk \
  split_dfm_2.config.arm64_v8a.apk \
  split_dfm_2.config.en.apk

adb shell monkey -p com.bukalapak.mitra -c android.intent.category.LAUNCHER 1
adb shell dumpsys window | grep mCurrentFocus      # harus .activity.HomeActivity / ToolbarActivity
```

**Lulus bila:** app terbuka sampai layar login, **tidak crash**. Kalau crash tepat setelah
splash (`libsigner.so` gagal load / deteksi environment), hentikan — kembali ke HP fisik.

---

## Gate 4 — Login + satu transaksi uji (gate paling kritis)

Login butuh OTP SMS/WA ke nomor terdaftar. Container tidak punya SIM — baca OTP di HP
Anda lalu ketik ke container:

```bash
adb shell input text "123456"     # setelah field OTP difokuskan
```

Setelah login, lakukan **satu pembayaran QRIS nyata** dengan nominal kecil, lalu:

```bash
adb shell dumpsys notification --noredact | grep -a "INV-"
```

**Lulus bila:** muncul satu record berisi `Pembayaran transaksi INV-GR-... sebesar Rp...`
di dalam container.

**Kalau gagal di gate ini:** kemungkinan besar akun/sesi ditolak karena environment
container. Saat itu terjadi, **jangan mengulang login berkali-kali** (memicu lockout /
flag risiko) — kembali ke HP fisik.

---

## Gate 5 — Pipeline notifikasi → VPS

Pilih salah satu (yang pertama paling sedikit kode baru):

**A. Pasang APK Saquone ini di container** (pipeline yang sudah terbukti):

```bash
adb install -r app/build/outputs/apk/release/app-release.apk
adb shell cmd notification allow_listener \
  com.saquone.notificationlistener/com.saquone.notificationlistener.service.SaquoneNotificationListener
# matikan doze di dalam Android container
adb shell dumpsys deviceidle disable
```

Lalu isi endpoint di UI (butuh screencap + `adb shell input tap`), atau lewat
`adb shell run-as` / backup data. Endpoint diarahkan ke VPS yang sama.

**B. Parser di host, tanpa memasang app apa pun di container:**

```bash
docker exec mitra-android dumpsys notification --noredact \
  | grep -a "INV-" | ...   # parse, dedup by INV, POST ke endpoint
```

Opsi B lebih ringan tapi rapuh: `dumpsys notification` hanya menampilkan notifikasi yang
masih ada di shade, jadi pembayaran bisa terlewat kalau notifikasinya sudah dibersihkan.
Opsi A menyimpan ke Room **sebelum** menyentuh jaringan, jadi tahan terhadap hal itu.

**Lulus bila:** pembayaran uji berikutnya sampai ke server VPS dengan `tx_id` yang benar.

---

## Gate 6 — Operasional (yang membuatnya benar-benar "live terus")

```bash
# 1. Snapshot SETELAH login berhasil — ini yang menyelamatkan Anda dari OTP ulang.
docker commit mitra-android mitra-android:sesi-$(date +%F)

# 2. Autostart sudah dari restart: unless-stopped; tambahkan di systemd bila perlu.
# 3. Watchdog: kirim heartbeat, alert bila mati >5 menit.
# 4. Rotasi log & cek disk (data Android tumbuh terus).
```

Tanpa watchdog, container yang diam 3 hari tetap akan terasa "live" sampai ada
pembayaran yang tidak masuk.

---

## Risiko yang tidak bisa dihilangkan secara teknis

1. **ToS & akun.** Menjalankan app merchant di lingkungan virtual dari IP datacenter
   berisiko dianggap anomali. Konsekuensi terburuk adalah akun merchant dibekukan —
   kerugian yang jauh lebih besar daripada biaya HP bekas.
2. **Deteksi environment.** Tidak ada Play Integrity di APK ini, tapi tidak ada jaminan
   server Mitra tidak menilai anomali dari sisi lain (IP, tanpa SIM, sensor).
3. **`libsigner.so`.** Ter-obfuscate; perilakunya hanya bisa diketahui dari hasil uji
   Gate 4.
4. **Rapuh terhadap update.** Setiap update APK bisa memunculkan pengecekan baru.

**Rekomendasi jujur:** HP Android bekas Rp500–900 ribu di lokasi kasir memberi
keandalan yang lebih tinggi dengan risiko akun mendekati nol, dan seluruh perangkat
lunak di repo ini sudah dirancang untuk itu (KeepAliveService, BootReceiver, Anti-Doze).
Redroid masuk akal kalau lokasi kasir tidak memungkinkan menaruh perangkat, dan Anda
menerima risiko akun di atas.
