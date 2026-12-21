# Saquone Notification Listener

[![License: GPL v3](https://img.shields.io/badge/License-GPL_v3-blue.svg)](LICENSE)
[![Self-Host Ready](https://img.shields.io/badge/Self--Host-Ready-orange.svg)](#)
[![Android Min SDK](https://img.shields.io/badge/Min_SDK-24-green.svg)](https://developer.android.com)
[![Target SDK](https://img.shields.io/badge/Target_SDK-36-brightgreen.svg)](https://developer.android.com)
[![Jetpack Compose](https://img.shields.io/badge/UI-Jetpack_Compose_M3-purple.svg)](https://developer.android.com/jetpack/compose)

Listener notifikasi Android **Self-Hosted** open-source untuk **QRIS**: membaca notifikasi pembayaran dari aplikasi merchant (seperti **DANA Bisnis** atau **Mitra Bukalapak**), meneruskannya ke server milikmu sendiri (*self-hosted*) secara aman via webhook, dan memverifikasi nominal transaksi secara otomatis.

Pilih aplikasi pembayaran yang ingin dibaca, atur **URL Endpoint**, selesai. Setiap notifikasi diteruskan sebagai HTTP JSON POST bertanda tangan **HMAC-SHA256**.

🔒 **100% Self-Hosted. Tanpa akun. Tanpa login. Tanpa server perantara pihak ketiga. 100% Privasi Terjamin.**

---

## 🌟 Fitur Utama

- **🎨 Material Design 3 & Material You (Dynamic Colors):** Tampilan visual modern yang menyesuaikan warna wallpaper HP secara otomatis di Android 12+ (HyperOS, OneUI, Pixel UI).
- **🎬 Material Motion Navigation:** Transisi perpindahan layar yang mulus dengan standar *Material 3 Shared Axis (X)* dan dukungan *Predictive Back Gesture*.
- **🔄 Pull-To-Refresh (Usap LAYAR ke Bawah):**
  - **Di Halaman Aplikasi:** Mengusap ke bawah langsung mengambil katalog gateway terbaru dari `qris-server` (`GET /gateways`).
  - **Di Halaman Log:** Mengusap ke bawah memicu *Flush & Sync Penuh* untuk mengirimkan antrean notifikasi pending dan memperbarui status verifikasi dari server secara *real-time*.
- **📜 Infinite Scroll dengan Paginasi:** Riwayat notifikasi di halaman Log dimuat secara bertahap (*batch 20 item per load*) sehingga tetap cepat dan efisien.
- **🛠️ Tombol "Update Parser & Simpan ke Room":** Mengunduh aturan regex parser dari `qris-server` dan menyimpannya secara permanen ke database lokal **Room DB** HP untuk dukungan offline.
- **🛡️ Strictly Active Catalog & Auto-Pruning:** Pembaca notifikasi memfilter secara ketat aplikasi yang aktif di katalog server. Aplikasi di luar katalog (seperti notifikasi promo atau driver) diabaikan secara otomatis.
- **📦 Katalog Bawaan = Batas Bawah:** `GET /gateways` hanya bisa **menambah atau menimpa** entri, tidak pernah menghapus. Kalau server difokuskan ke satu gateway, 11 gateway lain yang dibawa APK tetap ada di Room dan tidak ada notifikasi pending yang dibuang.
- **⚡ Reliable Outbox Pattern (Anti Loss):** Notifikasi selalu disimpan ke Room DB lokal terlebih dahulu sebelum dikirim. Jika sinyal mati atau aplikasi dimatikan OS, notifikasi tersimpan aman dan dikirim otomatis saat online kembali.
- **🩺 Self-Diagnostic Tool ("Tes Sekarang"):** Fitur `ListenerProbe` untuk membuktikan apakah listener aktif dan ter-bind oleh sistem Android, lengkap dengan bantuan pintasan *Autostart*, *Optimasi Baterai*, dan panduan vendor HP (*Don'tKillMyApp*).
- **🧹 Deduplikasi Teks Notifikasi:** `EXTRA_TEXT` dan `EXTRA_BIG_TEXT` digabung tanpa mengulang isi yang sama. Banyak aplikasi (termasuk Mitra Bukalapak) mengisi keduanya identik; penggabungan naif menghasilkan teks dobel yang membengkakkan outbox dan merusak indeks dedup.

---

## 🚀 Cara Penggunaan

1. **Pasang & Buka APK** di HP Android.
2. Isi **URL Endpoint** (contoh: `http://192.168.1.10:8080/notification`) dan *Secret Key* HMAC (opsional).
3. Berikan izin **Akses Notifikasi** saat diminta.
4. Di tab **Aplikasi**, aktifkan switch untuk aplikasi pembayaran yang ingin dibaca (contoh: **DANA Bisnis**).
5. Di tab **Status**, tekan **"Tes sekarang"** untuk memverifikasi layanan aktif.

---

## ⚙️ Aplikasi Gateway & Katalog

Aplikasi ini bersifat **Config-Driven**: daftar aplikasi pembayaran yang didukung **tidak di-hardcode di APK**, melainkan datang dari server (`GET /gateways`) dan di-cache ke **Room DB**.

Menambah dukungan bank/e-wallet baru cukup dilakukan di sisi server tanpa perlu rilis ulang APK:

```bash
qris-server -catalog gateways-custom.json
```

Lalu tekan tombol **"Update Parser & Simpan ke Room"** atau usap layar ke bawah (*Pull-To-Refresh*) di tab Aplikasi.

### Gateway yang sudah terverifikasi

| Gateway | Package | Status | Pola nominal |
|---|---|---|---|
| Mitra Bukalapak | `com.bukalapak.mitra` | ✅ terverifikasi di perangkat | `(?i)sebesar\s+Rp\s?([0-9.,]+)` |
| DANA Bisnis | `id.dana` | ✅ terverifikasi | `(?i)Rp\s?([0-9.,]+)\s*diterima` |

Sisanya masih `verified: false` — polanya ditulis dari dokumentasi/dugaan, belum diuji terhadap notifikasi nyata.

---

## 🧪 Menambah Gateway Baru (Riset Dulu, Baru Tulis Pola)

Menulis pola regex tanpa melihat teks notifikasi aslinya adalah cara paling umum membuat integrasi yang **gagal diam-diam**: listener tidak error, tidak crash, hanya tidak pernah meneruskan apa pun.

Alur yang benar ada tiga langkah.

### 1. Buktikan notifikasinya ada dan teksnya bisa dibaca

```bash
./scripts/recon-mitra.sh            # snapshot notifikasi yang ada di shade
./scripts/recon-mitra.sh --watch    # streaming: nyalakan, lalu bayar QRIS
```

Script ini mencetak `package`, `android.title`, `android.text`, `android.bigText`, dan `channel`. Yang dicari:

- **Package name persis** — salah satu huruf saja, notifikasi tidak akan pernah cocok.
- **Apakah nominal ada di `EXTRA_TITLE` / `EXTRA_TEXT` / `EXTRA_BIG_TEXT`.** Hanya tiga kolom itu yang dibaca `ingest()`. Kalau aplikasinya memakai `RemoteViews` kustom tanpa `bigText`, teksnya tidak akan pernah terlihat oleh listener — dan tidak ada regex yang bisa menolong.
- **Channel notifikasi.** Ini penting untuk membedakan notifikasi pembayaran dari notifikasi promo.

### 2. Uji pola terhadap teks asli

Jalankan penerima webhook lokal yang juga melayani `GET /gateways`, sehingga katalog bisa diiterasi **tanpa rebuild APK**:

```bash
SECRET=rahasia123 PORT=8099 python3 scripts/test-receiver.py
```

Isi endpoint di aplikasi dengan `http://<IP-LAN-Mac>:8099/notification`, lalu tekan **"Update Parser & Simpan ke Room"**. Setiap POST akan dicetak lengkap dengan status HMAC dan hasil parsing nominalnya.

### 3. Baru tulis ke katalog

Masukkan entri ke `gateways.json` di sisi server (atau `app/src/main/assets/gateways.json` untuk bawaan APK), lalu tandai `"verified": true` hanya setelah satu notifikasi nyata berhasil diparse dengan nominal yang benar.

---

## 🐛 Jebakan yang Sudah Diketahui

Bug-bug berikut ditemukan lewat pengujian pada perangkat nyata (realme RMX1851, Android 11) dan **tidak terlihat dari membaca kode saja**.

### 1. Notifikasi promo bisa menyamar jadi pembayaran

Mitra Bukalapak mengirim promo di channel `mitra_bukalapak_campaign` dengan teks:

```
Liga PDAM masih panas! Kejar poin dan rebut kesempatan raih saldo Rp500.000!
```

Pola lebar `(?i)Rp\s?([0-9.,]+)` menangkap `Rp500.000` dan melaporkannya sebagai pembayaran masuk. Karena itu pola untuk gateway ini **dijangkarkan pada kata `sebesar`**, yang hanya muncul di notifikasi pembayaran:

```
Pembayaran transaksi INV-GR-00061CRKZ sebesar Rp1 berhasil diproses. Klik buat cek saldo kamu
```

> **Saat menambah gateway baru:** jangan pernah memakai pola `Rp` telanjang kalau aplikasi itu juga mengirim promosi. Cari kata jangkar yang hanya ada di notifikasi transaksi (`sebesar`, `diterima`, `masuk`, nomor invoice), lalu uji dengan teks promo sebagai kasus negatif.

### 2. Nominal sen terbaca seratus kali lipat

Format baku Indonesia memakai titik sebagai pemisah ribuan dan koma sebagai desimal. Membuang keduanya tanpa pandang bulu membuat `Rp1.426,00` terbaca **142600**, sehingga pembayaran sah tidak akan pernah cocok dengan tagihan mana pun. `parseAmount()` sekarang memperlakukan koma sebagai desimal hanya jika di belakangnya ada 1-2 digit.

> **Catatan:** `qris-server` (Go) dan Worker Cloudflare dulu memakai normalisasi naif yang sama. Keduanya sudah diperbaiki bersamaan dengan `Parse.kt`, jadi nominal yang ditampilkan aplikasi, dihitung server, dan dicocokkan dengan tagihan kini identik untuk notifikasi bersen.

### 3. Teks notifikasi terduplikasi

`EXTRA_TEXT` dan `EXTRA_BIG_TEXT` yang isinya identik dulu digabung apa adanya, menghasilkan teks dobel persis. Ini membengkakkan outbox dan merusak unique index dedup `(pkg, text, postedAt)`. Sekarang ditangani `joinBodyText()`, termasuk kasus `EXTRA_TEXT` yang dipotong elipsis (`…`) sementara versi penuhnya ada di `EXTRA_BIG_TEXT`.

### 4. Notifikasi tidak pernah terkirim di Android 11 ke bawah

Ini bug paling merusak, dan gejalanya menyesatkan: notifikasi **tertangkap** dengan benar ke Room DB, tetapi tidak pernah sampai ke server. Tidak ada error di UI, tidak ada baris `failed` — antrean hanya diam di status `pending`.

Penyebabnya `FlushWorker` memakai `setExpedited()`. Di Android 11 ke bawah (API < 31) expedited work berjalan sebagai *foreground service*, dan WorkManager memanggil `CoroutineWorker.getForegroundInfo()` sebelum menjalankan worker. Tanpa override, method itu melempar `IllegalStateException: Not implemented`, worker berakhir `FAILURE`, dan WorkManager **tidak menjadwalkan ulang** (`reschedule = false`).

```
E WM-WorkerWrapper: java.lang.IllegalStateException: Not implemented
    at androidx.work.CoroutineWorker.getForegroundInfo(CoroutineWorker.kt:92)
I WM-WorkerWrapper: Worker result FAILURE
D WM-Processor: ... executed; reschedule = false
```

Karena `getForegroundInfo()` kini mengembalikan `ForegroundInfo` dengan tipe `dataSync`, service milik library WorkManager juga harus mendeklarasikan atribut itu, kalau tidak seluruh proses aplikasi crash:

```
IllegalArgumentException: foregroundServiceType 0x00000001 is not a subset of
foregroundServiceType attribute 0x00000000 in service element of manifest file
```

Karena itu `AndroidManifest.xml` menambahkan `android:foregroundServiceType="dataSync"` pada `androidx.work.impl.foreground.SystemForegroundService` lewat `tools:node="merge"`.

> **Cara memverifikasi sendiri:** matikan layar, terima satu pembayaran, lalu periksa apakah POST benar-benar keluar dari HP (lihat log penerima di `scripts/test-receiver.py`) — jangan hanya melihat status di aplikasi. Sebelum diperbaiki, satu-satunya cara notifikasi terkirim adalah membuka aplikasi dan mengusap layar ke bawah, karena jalur itu memanggil `outbox.flush()` langsung tanpa WorkManager.

### 5. Tab Aplikasi crash kalau katalog memuat package duplikat

Gejalanya: aplikasi langsung tertutup setiap kali tab **Aplikasi** dibuka, tanpa pesan apa pun.

```
FATAL EXCEPTION: main
java.lang.IllegalArgumentException: Key "com.android.shell" was already used.
If you are using LazyColumn/Row please make sure you provide a unique key for each item.
```

Katalog datang dari jaringan dan **tidak menjamin** satu package hanya diklaim satu gateway — satu aplikasi merchant bisa saja menangani QRIS sekaligus e-wallet. Daftar baris dibuat dengan `flatMap { gateway -> gateway.packages }`, lalu `LazyColumn` memakai `key = { it.packageName }`. Begitu ada package yang muncul dua kali, Compose melempar `IllegalArgumentException` dan seluruh aplikasi mati.

Sekarang `buildGatewayApps()` mereduksi daftar itu menjadi satu baris per package, dan bila beberapa gateway mengklaim package yang sama, yang `verified` didahulukan agar label pola yang benar yang ditampilkan.

> **Pelajaran umum:** semua yang berasal dari `GET /gateways` harus diperlakukan sebagai input tak tepercaya. Prinsip yang sama sudah dipakai `parseAmount()` (pola malformed dilewati, bukan crash) — sekarang berlaku juga untuk daftar aplikasi.

### 6. Tombol "Update Parser & Simpan ke Room" mengosongkan daftar aplikasi

Gejalanya menyesatkan: pesannya **"Aturan parser berhasil diperbarui & disimpan ke Room DB"**, tapi sesudahnya tab **Aplikasi** hampir kosong, switch yang tadinya aktif mati sendiri, dan antrean notifikasi pending hilang.

Penyebabnya `Catalog.save()` menyimpan daftar server apa adanya lalu memanggil `deleteMissing()`. Saat katalog server difokuskan ke satu gateway saja (`dana`), sinkron yang "berhasil" itu:

- menghapus 11 gateway lain dari tabel `gateway` di Room,
- `pruneWatched()` mengosongkan package lain dari daftar yang dibaca,
- `purgeUnmatchedPackages()` **membuang notifikasi pending** milik package tersebut — pembayaran yang belum terkirim ikut lenyap.

Sekarang `mergeCatalog()` menggabungkan `assets/gateways.json` dengan jawaban server, dan entri server menang bila `key`-nya sama. Menghapus dukungan gateway berarti merilis APK baru, bukan mengubah jawaban `/gateways`. `Catalog.current()` juga mengisi ulang entri bawaan yang hilang karena sinkron versi lama, jadi perangkat yang sudah terlanjur kena tidak perlu install ulang — cukup buka tab Aplikasi.

> **Pelajaran umum:** sinkron dari jaringan tidak boleh bersifat destruktif terhadap data lokal yang belum terkirim. Kalau butuh menghapus, hapus hanya yang bisa diambil ulang dari server.

### 7. Notifikasi Mitra Bukalapak tertahan saat layar mati (Deep Doze & FCM `priority=NORMAL`)

Gejalanya sangat menipu: Wi-Fi tetap menyala, `SaquoneNotificationListener` ter-bind, dan `KeepAliveService` aktif, tetapi notifikasi pembayaran baru muncul (dan langsung terverifikasi dalam <1 detik) **begitu layar HP dinyalakan**.

Penyebabnya dibuktikan dari `dumpsys activity service com.google.android.gms/.gcm.GcmService` di realme RMX1851 (Android 11):

1. **Mitra Bukalapak mengirim push pembayaran sebagai `priority=NORMAL`** (bukan `HIGH`).
2. **Realme/ColorOS masuk Deep Doze (`deep-idle`) hanya ~3 menit setelah layar mati** (jauh lebih cepat dari AOSP ~60 menit), lalu Google Play Services mengirim **`enter doze bit`** ke `mtalk.google.com`.
3. Begitu *doze bit* aktif, **server FCM Google sendiri yang menahan semua push `priority=NORMAL`** sampai HP keluar dari Deep Doze — tidak ada `WakeLock`, `WifiLock`, atau *Foreground Service* aplikasi biasa yang bisa mencegah `DeviceIdleController` masuk `deep-idle` saat layar mati dan tidak dicas.

Tiga jalan keluar yang benar-benar menembus masalah ini untuk HP siaga pembayaran:

- **Colok charger terus (paling ideal & tahan restart):** saat `mCharging=true`, Android menonaktifkan Doze secara otomatis dengan layar tetap mati total.
- **Toggle "Anti-Doze (Shizuku)" di tab Status (layar mati total, tanpa Mac):** menjalankan `cmd deviceidle disable`/`enable` langsung dari APK lewat [Shizuku](https://shizuku.rikka.app/) (bisa dinyalakan di HP lewat *Wireless Debugging* di Android 11+). Bila toggle ON, Deep Doze otomatis dimatikan lagi setiap Shizuku kembali aktif setelah restart.
- **Matikan Doze lewat ADB (`./scripts/standby-adb.sh`):** menjalankan `adb shell dumpsys deviceidle disable` (non-root) sehingga layar tetap mati total sementara push `priority=NORMAL` turun dalam ~130 ms (perlu dijalankan ulang bila HP di-restart).
- **Layar Siaga Gelap (mandiri di dalam aplikasi):** tombol **"Buka Layar Siaga Gelap"** di kartu **Mode Siaga Pembayaran** tab Status menjaga layar hitam pekat `#000000` pada kecerahan 1% (`FLAG_KEEP_SCREEN_ON`) agar Android tidak pernah masuk Deep Doze tanpa butuh charger maupun ADB.

> **Yang sudah diuji dan TIDAK mempan di Realme RMX1851 (Android 11):** memperpanjang `Settings.Global.device_idle_constants` menjadi 7 hari (lewat `WRITE_SECURE_SETTINGS`) tetap diterobos oleh fitur bawaan ColorOS **`Smartdoze:check` + `DeviceIdleHelper`** (UID 1000) dalam ~5 menit setelah layar mati, lalu `GcmService` kembali masuk doze (`mState=IDLE mLightState=OVERRIDE`). Karena itu opsi tersebut dihapus dari aplikasi agar tidak menyesatkan.

---

## 📩 Format HTTP Webhook Payload

Setiap notifikasi yang tertangkap dikirim via HTTP POST:

```http
POST /notification HTTP/1.1
Host: server-kamu.com
Content-Type: application/json
X-Signature: c3ab8ff13720e8ad9047dd39466b3c8974e592c2fa383d4a3960714caef0c4f2

{
  "package_name": "id.dana",
  "title": "Pembayaran Masuk",
  "text": "Rp1.426 diterima DANA Bisnis.",
  "posted_at": 1787117948509
}
```

* **Header `X-Signature`:** Hasil HMAC-SHA256 hex digest dari raw JSON body menggunakan *Secret Key* yang kamu atur.
* **`posted_at`:** Epoch timestamp milidetik (`StatusBarNotification.postTime`) saat notifikasi muncul di HP.
* **Respon Server:** Balas dengan HTTP Status Code `2xx` (misal `200 OK`) untuk mengonfirmasi sukses. Jika server membalas selain `2xx` atau koneksi terputus, notifikasi akan tersimpan di antrean Room dan dicoba ulang secara otomatis.

---

## 💻 Server Pasangan Resmi

Aplikasi ini merupakan pasangan resmi dari modul library open-source **[github.com/saquone/qris](https://github.com/Saquone/qris)** (Go, MIT License):

```bash
# 1. Jalankan qris-server
go install github.com/saquone/qris/cmd/qris-server@latest
qris-server -secret secret_rahasia_kamu

# 2. Buat tagihan QRIS dinamis (misal Rp1.000 + kode unik 426 = Rp1.426)
curl -X POST http://localhost:8080/charges -d '{"amount":1000}'
# → {"id":3,"amount":1426,"payload":"0002010102122665...","status":"pending"}

# 3. Setelah pembeli membayar Rp1.426 via QRIS, listener akan meneruskan notifikasi
#    dan server otomatis mengubah status tagihan menjadi lunas ("paid")!
curl http://localhost:8080/charges/3
# → {"id":3,"status":"paid","paid_at":1787117996120}
```

---

## 🛠️ Kompilasi & Build

```bash
# Build APK Debug
./gradlew assembleDebug

# Build APK Release (membutuhkan secrets/keystore.properties jika signed)
./gradlew assembleProdRelease

# Jalankan Unit Tests
./gradlew test
```

* **Persyaratan Build:** JDK 17, Android SDK (`minSdk 24`, `targetSdk 36`).
* **Teknologi:** Kotlin, Jetpack Compose Material 3, Navigation 3 (`androidx.navigation3`), Room DB, WorkManager, OkHttp3, Kotlin Serialization.

### Pasang toolchain dari nol (macOS)

Kalau `java` dan Android SDK belum ada:

```bash
# JDK 17
curl -L -o /tmp/jdk17.tar.gz "https://api.adoptium.net/v3/binary/latest/17/ga/mac/aarch64/jdk/hotspot/normal/eclipse"
tar xzf /tmp/jdk17.tar.gz -C /tmp
mkdir -p ~/Library/Java/JavaVirtualMachines
mv /tmp/jdk-17*.jdk ~/Library/Java/JavaVirtualMachines/temurin-17.jdk
export JAVA_HOME=~/Library/Java/JavaVirtualMachines/temurin-17.jdk/Contents/Home

# Android SDK (cmdline-tools)
curl -L -o /tmp/cmdtools.zip "https://dl.google.com/android/repository/commandlinetools-mac-13114758_latest.zip"
unzip -q /tmp/cmdtools.zip -d /tmp/cmdline-tools
mkdir -p ~/Library/Android/sdk/cmdline-tools
mv /tmp/cmdline-tools/cmdline-tools ~/Library/Android/sdk/cmdline-tools/latest
SDKM=~/Library/Android/sdk/cmdline-tools/latest/bin/sdkmanager
yes | "$SDKM" --licenses
"$SDKM" --install "platforms;android-36" "build-tools;36.0.0" "platform-tools"

# Wajib: Gradle butuh sdk.dir
echo "sdk.dir=$HOME/Library/Android/sdk" > local.properties
```

### Skrip bantu

| Skrip | Kegunaan |
|---|---|
| `scripts/recon-mitra.sh` | Membaca notifikasi langsung dari HP via ADB untuk menemukan package, teks, dan channel. Jalankan `--watch` lalu bayar QRIS. |
| `scripts/standby-adb.sh` | Mematikan Deep/Light Doze via ADB (`dumpsys deviceidle disable`) & memeriksa status listener, Mode Siaga, dan outbox pada HP kasir siaga. |
| `scripts/test-receiver.py` | Penerima webhook lokal + `GET /gateways`. Memverifikasi HMAC dan mem-parse nominal, tanpa perlu `qris-server`. |

```bash
# Uji unit (parser nominal + deduplikasi teks + fixture notifikasi nyata)
./gradlew testDebugUnitTest

# Build, pasang, lalu beri izin listener tanpa menyentuh layar HP
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell cmd notification allow_listener \
  com.saquone.notificationlistener/com.saquone.notificationlistener.service.SaquoneNotificationListener
```

### Uji terhadap teks notifikasi nyata

`NotifikasiNyataTest` membaca **pola dari `app/src/main/assets/gateways.json`** (katalog yang benar-benar
dibundel ke APK) dan mencocokkannya dengan fixture `app/src/test/resources/notifikasi-nyata.json`.
Fixture yang sama dipakai uji Worker Cloudflare, jadi parser APK dan server tidak bisa berbeda
pendapat soal teks yang sama.

Tiap kasus menyimpan catatan asal-usulnya, misalnya pembayaran sungguhan yang melunasi tagihan #4:

```
Pelanggan berhasil bayar pakai kode QR!
Pembayaran transaksi INV-GR-00061N1U0 sebesar Rp1.688 berhasil diproses. Klik buat cek saldo kamu
```

Untuk memastikan test tidak lulus kosong, coba rusak polanya: mengganti pola Mitra dengan versi lama
(`sebesar\s+Rp\s?…`) membuat `mitra-idr` gagal dengan `expected:<10000> but was:<null>`.

> Saat menerima notifikasi yang tidak terbaca, **jangan menebak pola**. Uji teks aslinya dulu lewat
> `POST /parse` dengan `package_name` (tidak menulis apa pun ke database), lalu tambahkan polanya ke
> katalog bersama teks itu sebagai kasus uji baru.

> `settings put secure enabled_notification_listeners` **gagal** di Android 11+ dengan `SecurityException: WRITE_SECURE_SETTINGS`. Pakai `cmd notification allow_listener` seperti di atas.

### Melihat isi outbox di HP

```bash
adb shell "run-as com.saquone.notificationlistener cat databases/listener.db"     > /tmp/evdb
adb shell "run-as com.saquone.notificationlistener cat databases/listener.db-wal" > /tmp/evdb-wal
sqlite3 /tmp/evdb "select id,pkg,status,amount,length(text),substr(text,1,45) from event order by id;"
```

Kolom `length(text)` adalah cara tercepat membuktikan deduplikasi bekerja: kalau teks tergabung dua kali, panjangnya persis dua kali lipat.

---

## 🔑 Hak Akses / Izin (Permissions)

| Izin Android | Kegunaan & Alasan |
|---|---|
| `BIND_NOTIFICATION_LISTENER_SERVICE` | Membaca notifikasi dari aplikasi merchant |
| `INTERNET` | Mengirim data notifikasi ke endpoint server kamu |
| `FOREGROUND_SERVICE` & `DATA_SYNC` | Memastikan pengiriman outbox bertahan saat layar mati |
| `POST_NOTIFICATIONS` | Mengirim notifikasi tes mandiri (`ListenerProbe`) |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Mencegah sistem mematikan listener di latar belakang |

* `QUERY_ALL_PACKAGES` **tidak digunakan**. Sebagai gantinya digunakan query intent `LAUNCHER` yang aman dan sesuai kebijakan Google Play Store / Android 11+.

---

## 📄 Lisensi

Proyek ini dirilis di bawah lisensi **[GNU General Public License v3.0 (GPL-3.0)](LICENSE)**.
Setiap modifikasi atau pendistribusian ulang wajib menyertakan kode sumber lengkap.
