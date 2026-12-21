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

## 📑 Daftar Isi

- [Fitur Utama](#-fitur-utama)
- [Cara Penggunaan](#-cara-penggunaan)
- [Arsitektur & Alur Kerja](#-arsitektur--alur-kerja)
- [Mode Siaga Pembayaran (Layar Mati 24/7)](#-mode-siaga-pembayaran-layar-mati-247)
  - [Perbandingan 4 Metode Anti-Deep-Doze](#perbandingan-4-metode-anti-deep-doze)
  - [Setup Shizuku (Toggle Anti-Doze di Dalam APK)](#setup-shizuku-toggle-anti-doze-di-dalam-apk)
  - [Checklist Pengaturan Realme / ColorOS](#checklist-pengaturan-realme--coloros)
- [Aplikasi Gateway & Katalog](#️-aplikasi-gateway--katalog)
- [Menambah Gateway Baru](#-menambah-gateway-baru-riset-dulu-baru-tulis-pola)
- [Jebakan yang Sudah Diketahui](#-jebakan-yang-sudah-diketahui)
- [Format HTTP Webhook Payload](#-format-http-webhook-payload)
- [Server Pasangan Resmi](#-server-pasangan-resmi)
- [Struktur Proyek](#-struktur-proyek)
- [Kompilasi, Build & Pengujian](#️-kompilasi-build--pengujian)
- [Hak Akses / Izin (Permissions)](#-hak-akses--izin-permissions)
- [Lisensi](#-lisensi)

---

## 🌟 Fitur Utama

- **🎨 Material Design 3 & Material You (Dynamic Colors):** Tampilan visual modern yang menyesuaikan warna wallpaper HP secara otomatis di Android 12+ (HyperOS, OneUI, Pixel UI).
- **🎬 Material Motion Navigation:** Transisi perpindahan layar dengan standar *Material 3 Shared Axis (X)* dan dukungan *Predictive Back Gesture* (Navigation 3).
- **⚡ Reliable Outbox + Direct Flush (Anti Loss):**
  - Setiap notifikasi disimpan ke **Room DB** terlebih dahulu sebelum menyentuh jaringan.
  - Listener memegang `PARTIAL_WAKE_LOCK` singkat dan langsung mencoba mengirim HTTP POST (*direct flush*) tanpa menunggu jadwal WorkManager.
  - Dilindungi `Mutex` anti-dobel kirim, *drain loop* (menangkap notif yang masuk saat POST sebelumnya sedang berjalan), timeout OkHttp terukur (`connect 8s`, `read/write 10s`, `call 15s`), dan fallback `FlushWorker` dengan `Result.retry()` backoff eksponensial 15 detik (hingga 5 percobaan).
- **🛡️ Mode Siaga Pembayaran (Opsional, untuk HP Kasir):**
  - **`KeepAliveService`** (*Foreground Service* tipe `specialUse`, aman tanpa batas 6 jam `dataSync` di Android 15+) menahan `PARTIAL_WAKE_LOCK` + `WifiLock` (`WIFI_MODE_FULL_LOW_LATENCY`) + watchdog 5 menit untuk cek rebind listener & menguras outbox.
  - **`BootReceiver`** otomatis memulihkan jadwal periodik, rebind listener, dan Mode Siaga setelah HP restart (`BOOT_COMPLETED`) atau aplikasi diperbarui (`MY_PACKAGE_REPLACED`).
  - **Anti-Doze (Shizuku):** toggle langsung di tab **Status** untuk menjalankan `cmd deviceidle disable`/`enable` tanpa root dan tanpa Mac, plus otomatis diterapkan ulang setiap Shizuku aktif kembali.
  - **Layar Siaga Gelap:** fallback 100% mandiri dari APK (layar hitam pekat `#000000`, kecerahan 1%, `FLAG_KEEP_SCREEN_ON`, anti burn-in, ketuk 2x untuk keluar) tanpa charger maupun ADB.
- **🔄 Pull-To-Refresh:**
  - **Tab Aplikasi:** mengusap ke bawah mengambil katalog gateway terbaru dari `GET /gateways`.
  - **Tab Log:** mengusap ke bawah memicu *Flush & Sync Penuh* untuk mengirim antrean pending dan menyegarkan status verifikasi dari server.
- **📜 Infinite Scroll dengan Paginasi:** riwayat notifikasi di tab Log dimuat bertahap (*batch 20 item*).
- **📦 Katalog Config-Driven & Batas Bawah:** `GET /gateways` hanya bisa **menambah atau menimpa** entri bawaan APK (`assets/gateways.json`), tidak pernah menghapus gateway lokal atau notifikasi pending.
- **🛠️ Tombol "Update Parser & Simpan ke Room":** mengunduh aturan regex parser dari server ke Room DB untuk penggunaan offline.
- **🩺 Self-Diagnostic Tool ("Tes Sekarang"):** `ListenerProbe` membuktikan listener benar-benar ter-bind oleh sistem Android (bukan sekadar izin aktif), hanya membatalkan notifikasi probe (`ID 4711`) agar notifikasi layanan lain tetap aman.
- **🧹 Deduplikasi Teks Notifikasi:** `joinBodyText()` menggabungkan `EXTRA_TEXT` dan `EXTRA_BIG_TEXT` tanpa mengulang isi yang sama, termasuk saat `EXTRA_TEXT` terpotong elipsis (`…`).

---

## 🚀 Cara Penggunaan

1. **Pasang & Buka APK** di HP Android.
2. Isi **URL Endpoint** (contoh: `http://192.168.1.10:8080/notification`) dan *Secret Key* HMAC (opsional).
3. Berikan izin **Akses Notifikasi** dan kecualikan aplikasi dari **Optimasi Baterai**.
4. Di tab **Aplikasi**, aktifkan switch untuk aplikasi pembayaran yang ingin dibaca (contoh: **DANA Bisnis**, **Mitra Bukalapak**).
5. Di tab **Status**, tekan **"Tes sekarang"** untuk memverifikasi listener ter-bind dan status berubah menjadi **"Hidup"**.
6. *(Khusus HP siaga pembayaran 24/7)*: aktifkan **Mode Siaga Pembayaran** di tab **Status** dan ikuti bagian [Mode Siaga Pembayaran](#-mode-siaga-pembayaran-layar-mati-247) di bawah.

---

## 🏗️ Arsitektur & Alur Kerja

```text
Notifikasi Merchant (DANA / Mitra Bukalapak / dll.)
        │
        ▼
SaquoneNotificationListener (onNotificationPosted)
        ├── Abaikan & batalkan hanya probe milik sendiri (ListenerProbe ID 4711)
        ├── Ambil PARTIAL_WAKE_LOCK singkat (timeout safety 20s)
        ├── Cocokkan package dengan katalog Room DB & daftar watched (DataStore)
        ├── Gabungkan EXTRA_TEXT + EXTRA_BIG_TEXT (joinBodyText, tanpa duplikat)
        ├── Parse nominal lokal untuk tampilan log (parseAmount)
        ├── Simpan ke Room DB (unique index: pkg + text + postedAt)
        └── Direct flush (Outbox.flush, Mutex + drain loop + OkHttp timeout)
                ├── Sukses 2xx → markSent (simpan verified & chargeId dari server)
                └── Gagal jaringan → markFailed → fallback FlushWorker
                                                  (setExpedited + ForegroundInfo dataSync
                                                   + Result.retry backoff eksponensial 15s)

Penjaga HP Siaga (opsional):
  KeepAliveService (specialUse) ──► WifiLock LOW_LATENCY + WakeLock + watchdog 5 menit
  BootReceiver                  ──► pulihkan schedulePeriodic + rebind + KeepAliveService
  DozeController (Shizuku)      ──► `cmd deviceidle disable/enable` langsung dari APK
  DarkStandbyScreen             ──► FLAG_KEEP_SCREEN_ON + layar hitam 1% (fallback mandiri)
```

> `WorkScheduler.schedulePeriodic()` (interval minimum 15 menit) juga didaftarkan sejak `ListenerApp.onCreate()`, bukan hanya dari ViewModel, agar tetap aktif saat proses dibangunkan OS di latar belakang.

---

## 🔋 Mode Siaga Pembayaran (Layar Mati 24/7)

Di banyak HP Android modern (terutama **Realme/ColorOS**), masalah notifikasi telat saat layar mati sering bukan berasal dari listener Saquone — melainkan dari **Deep Doze** yang menahan push FCM `priority=NORMAL` (lihat [Jebakan #7](#7-notifikasi-mitra-bukalapak-tertahan-saat-layar-mati-deep-doze--fcm-prioritynormal)).

### Perbandingan 4 Metode Anti-Deep-Doze

| Metode | Layar | Butuh Charger? | Butuh Mac/ADB? | Tahan Restart? | Catatan |
|---|---|---|---|---|---|
| **1. Colok charger terus** | **Mati total** | Ya | Tidak | **Ya (otomatis)** | *Best case* mutlak. Saat `mCharging=true`, Android otomatis mematikan Doze. |
| **2. Anti-Doze (Shizuku)** *(toggle di tab Status)* | **Mati total** | Tidak | Tidak *(cukup di HP)* | Semi-otomatis *(re-start Shizuku)* | Terbukti di RMX1851: `cmd deviceidle disable` menghentikan `Smartdoze` & push turun <1 detik. |
| **3. Skrip `./scripts/standby-adb.sh`** | **Mati total** | Tidak | Ya (saat reboot) | Tidak *(ulangi skrip)* | Paling ringan bila HP selalu dekat Mac; menjalankan `dumpsys deviceidle disable`. |
| **4. Layar Siaga Gelap** *(tombol di tab Status)* | Menyala redup (1%) | Tidak | Tidak | Ya *(asal dibuka)* | Fallback 100% mandiri di APK. Di panel LCD, backlight tetap hidup (baterai lebih boros). |

### Setup Shizuku (Toggle Anti-Doze di Dalam APK)

1. Pasang aplikasi **[Shizuku](https://shizuku.rikka.app/)** (bisa lewat tombol **"Unduh Shizuku"** di kartu *Mode Siaga Pembayaran* tab Status).
2. Di HP **Realme / Oppo**, buka **Opsi Pengembang** → aktifkan **"Nonaktifkan pemantauan izin"** (*Disable permission monitoring*) agar Shizuku diizinkan menjalankan perintah shell.
3. Aktifkan Shizuku dengan salah satu cara berikut:
   - **Tanpa Mac (Android 11+):** buka Shizuku → **Pairing** → masukkan kode dari *Opsi Pengembang → Wireless Debugging → Pair device with pairing code* → tekan **Start**.
   - **Dari Mac (bila ADB sudah terhubung, tidak perlu disconnect):**
     ```bash
     # Shizuku v13.5+ (libshizuku.so)
     APKDIR=$(adb shell pm path moe.shizuku.privileged.api | sed 's/^package://;s|/base\.apk||;s/\r//')
     STARTER=$(adb shell "find '$APKDIR/lib' -name 'libshizuku.so'" | head -1 | tr -d '\r')
     adb shell "$STARTER"
     ```
     *(Untuk Shizuku versi lama yang masih menyediakan `start.sh`: `adb shell sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh`.)*
4. Buka Saquone → tab **Status** → kartu **Mode Siaga Pembayaran** → tap **"Beri izin Shizuku"** → pilih **Izinkan selalu**.
5. Aktifkan switch **Anti-Doze (Shizuku)**.
   - Saat **ON**: `cmd deviceidle enabled deep` & `light` berubah menjadi `0` (`mDeepEnabled=false`, `mLightEnabled=false`).
   - Saat **OFF**: kembali menjadi `1` (Doze normal sistem).
   - Bila HP restart, cukup nyalakan ulang Shizuku di HP — Saquone akan otomatis menjalankan `cmd deviceidle disable` kembali saat binder Shizuku terhubung (`ListenerApp`).

### Checklist Pengaturan Realme / ColorOS

Lakukan untuk **Saquone** *sekaligus* **aplikasi merchant** (seperti Mitra Bukalapak / DANA Bisnis):

1. **Pengaturan → Baterai → Pengaturan lanjutan:**
   - Matikan **Pengoptimalan siaga tidur** (*Sleep standby optimization*).
   - Matikan **Pembekuan cepat aplikasi** (*App Quick Freeze*) untuk Saquone dan aplikasi merchant.
2. **Info Aplikasi → Penggunaan baterai:**
   - Aktifkan **Izinkan aktivitas latar belakang** (*Allow background activity*).
   - Aktifkan **Izinkan mulai otomatis** (*Allow auto-launch*).
   - Kecualikan dari **Optimasi baterai** (Doze whitelist).
3. **Recent Apps:** kunci (*Lock*) kartu Saquone agar tidak dibersihkan pengelola RAM.

---

## ⚙️ Aplikasi Gateway & Katalog

Aplikasi ini bersifat **Config-Driven**: daftar aplikasi pembayaran yang didukung tidak hanya di-hardcode di APK, melainkan datang dari server (`GET /gateways`) dan di-cache ke **Room DB**.

Menambah dukungan bank/e-wallet baru cukup dilakukan di sisi server tanpa perlu rilis ulang APK:

```bash
qris-server -catalog gateways-custom.json
```

Lalu tekan tombol **"Update Parser & Simpan ke Room"** atau usap layar ke bawah (*Pull-To-Refresh*) di tab Aplikasi.

### Gateway yang sudah terverifikasi

| Gateway | Package | Status | Pola nominal (catatan) |
|---|---|---|---|
| Mitra Bukalapak | `com.bukalapak.mitra` | ✅ terverifikasi di perangkat | Berjangkar pada kata transaksi (`sebesar`, dll.) — lihat `app/src/main/assets/gateways.json` |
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

Masukkan entri ke `gateways.json` di sisi server (atau `app/src/main/assets/gateways.json` untuk bawaan APK), tambahkan teks nyatanya ke `app/src/test/resources/notifikasi-nyata.json`, lalu tandai `"verified": true` hanya setelah satu notifikasi nyata berhasil diparse dengan nominal yang benar.

---

## 🐛 Jebakan yang Sudah Diketahui

Bug-bug berikut ditemukan lewat pengujian pada perangkat nyata (**realme RMX1851, Android 11 / ColorOS**) dan **tidak terlihat dari membaca kode saja**.

### 1. Notifikasi promo bisa menyamar jadi pembayaran

Mitra Bukalapak mengirim promo di channel `mitra_bukalapak_campaign` dengan teks:

```
Liga PDAM masih panas! Kejar poin dan rebut kesempatan raih saldo Rp500.000!
```

Pola lebar `(?i)Rp\s?([0-9.,]+)` menangkap `Rp500.000` dan melaporkannya sebagai pembayaran masuk. Karena itu pola untuk gateway ini **dijangkarkan pada kata transaksi** (misalnya `sebesar`), yang hanya muncul di notifikasi pembayaran:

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

Selain itu, `SaquoneNotificationListener` kini juga melakukan *direct flush* dengan `PARTIAL_WAKE_LOCK` singkat dan `FlushWorker` mengembalikan `Result.retry()` saat gagal jaringan.

> **Cara memverifikasi sendiri:** matikan layar, terima satu pembayaran, lalu periksa apakah POST benar-benar keluar dari HP (lihat log penerima di `scripts/test-receiver.py`) — jangan hanya melihat status di aplikasi.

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

Penyebabnya dibuktikan langsung dari `dumpsys activity service com.google.android.gms/.gcm.GcmService` dan `dumpsys power` di realme RMX1851 (Android 11):

1. **Mitra Bukalapak mengirim push pembayaran sebagai `priority=NORMAL`** (bukan `HIGH`):
   ```text
   Successful broadcast to com.bukalapak.mitra (... priority=NORMAL)
   ```
2. **Realme/ColorOS memaksa masuk Deep Doze (`deep-idle`) hanya ~3–5 menit setelah layar mati** lewat proses sistem **`Smartdoze:check` + `DeviceIdleHelper`** (UID `1000`), lalu Google Play Services mengirim **`enter doze bit`** ke `mtalk.google.com`.
3. Begitu *doze bit* aktif, **server FCM Google sendiri yang menahan semua push `priority=NORMAL`** sampai HP keluar dari Deep Doze. Tidak ada `WakeLock`, `WifiLock`, atau *Foreground Service* aplikasi biasa yang bisa mencegah `DeviceIdleController` masuk `deep-idle` saat layar mati dan tidak dicas.

**Bukti nyata di RMX1851 saat `dumpsys deviceidle disable` dijalankan (layar tetap mati total):**

```text
07:12:47.836  GcmService: Client Exiting doze
07:12:47.967  GcmService: Received com.bukalapak.mitra   (131 ms kemudian!)
07:12:49.047  GcmService: Successful broadcast to com.bukalapak.mitra (priority=NORMAL)
→ listener.db #239 (Rp1.936, chargeId=30, verified=1)
```

> **Yang sudah diuji dan TIDAK mempan di Realme RMX1851 (Android 11):**
> - Memperpanjang `Settings.Global.device_idle_constants` menjadi **7 hari** (`+7d0h0m0s0ms` lewat `WRITE_SECURE_SETTINGS`) tetap diterobos oleh **`Smartdoze:check` + `DeviceIdleHelper`** dalam ~5 menit (`mState=IDLE mLightState=OVERRIDE`, `Client Entering doze`). Karena itu opsi tersebut dihapus dari aplikasi agar tidak menyesatkan.
> - `WakeLock.acquire(timeout)` yang diperpanjang ulang pada objek yang sama tidak membatalkan timer `mReleaser` sebelumnya di AOSP, sehingga lock sempat lepas sendiri 2 detik setelah re-acquire. `KeepAliveService` sekarang memakai `acquire()` tanpa timeout bertumpuk dan melepasnya pasti di `onDestroy()`.
> - Prioritas FCM (`priority=NORMAL`) ditentukan server backend Mitra Bukalapak, sehingga tidak bisa diubah dari HP maupun ADB.

**Solusi yang terbukti mempan** dijelaskan lengkap di bagian [Mode Siaga Pembayaran](#-mode-siaga-pembayaran-layar-mati-247) (colok charger, toggle **Anti-Doze (Shizuku)**, `./scripts/standby-adb.sh`, atau **Layar Siaga Gelap**).

*(Catatan: uji 6 menit layar mati tanpa charger dengan toggle **Anti-Doze (Shizuku)** ON di RMX1851 tetap bertahan di `deep: 0`, `light: 0`, `mState=ACTIVE`, `mtalk.google.com:5228` connected.)*

### 8. Socket TCP `:5228` putus diam-diam akibat NAT timeout router (`Close err:6`)

Bahkan setelah Deep Doze mati (`deep: 0`, `light: 0`), notifikasi masih bisa tertahan 2–10 menit jika router/ISP Wi-Fi memutus koneksi TCP `mtalk.google.com:5228` yang diam (terjadi pada IPv6 maupun IPv4). Google Play Services hanya mengirim heartbeat bawaan tiap **9–10 menit**, lalu menunggu **60 detik timeout** sebelum `Close err:6` dan reconnect.

**Temuan yang terukur langsung di RMX1851:**
- `Rp 1.469` (`INV-GR-00063WDHN`): terkirim `14:18:31`, tertahan sampai reconnect `14:21:10` (**2m 39s**).
- `Rp 1.330` (`INV-GR-00063WF5U`): terkirim `14:24:29`, langsung turun **490 ms** tepat setelah heartbeat `GTALK_HEARTBEAT` + `MCS_HEARTBEAT` memicu reconnect (`14:26:14`).
- **NAT idle timeout router** ≈ **~60 detik** (`+59s` selalu dapat `Ack` 42 ms, `+62s` sudah `Close err:6`).
- **Cooldown internal GMS** untuk `GTALK_HEARTBEAT` ≈ **~60 detik** (interval `45s` ditolak di tick pertama sehingga melompat ke `90s`).
- **Alarm alignment ColorOS:** `setExactAndAllowWhileIdle()` ditahan hingga +4 menit saat layar mati; `setAlarmClock()` tidak di-align (`0 ms` drift).

`KeepAliveService` sekarang mengirim heartbeat `GTALK_HEARTBEAT` + `MCS_HEARTBEAT` setiap **62 detik** menggunakan `AlarmManager.setAlarmClock()` (lewat Shizuku bila aktif, atau fallback broadcast langsung), sehingga jeda terburuk turun dari **~10 menit** menjadi **maksimal ~1–2 menit**. Untuk mencapai **0 `Close err:6`**, gunakan **data seluler** atau naikkan *TCP idle timeout* di router Wi-Fi.

---

## 📩 Format HTTP Webhook Payload

Setiap notifikasi yang tertangkap dikirim via HTTP POST:

```http
POST /notification HTTP/1.1
Host: server-kamu.com
Content-Type: application/json
X-Signature: c3ab8ff13720e8ad9047dd39466b3c8974e592c2fa383d4a3960714caef0c4f2

{
  "package_name": "com.bukalapak.mitra",
  "title": "Pelanggan berhasil bayar pakai kode QR!",
  "text": "Pembayaran transaksi INV-GR-00063VTZ9 sebesar Rp1.896 berhasil diproses.",
  "posted_at": 1787117948509,
  "tx_id": "INV-GR-00063VTZ9"
}
```

* **Header `X-Signature`:** Hasil HMAC-SHA256 hex digest dari raw JSON body menggunakan *Secret Key* yang kamu atur.
* **`posted_at`:** Epoch timestamp milidetik (`StatusBarNotification.postTime`) saat notifikasi muncul di HP.
* **`tx_id`:** ID transaksi milik aplikasi merchant, diambil dari teks notifikasi (`INV-GR-...` untuk
  Mitra Bukalapak). Bernilai `null` untuk notifikasi yang tidak membawa ID. Server sebaiknya memakai
  field ini sebagai kunci idempoten: pengiriman ulang notifikasi yang sama tidak boleh menjadi dua
  transaksi. Dedup lokal di APK memakai unique index `(pkg, txId)`, jadi notifikasi yang ter-sweep
  ulang saat listener rebind tidak menghasilkan baris baru.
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

## 🗂️ Struktur Proyek

```text
app/src/main/
├── assets/gateways.json                  # Katalog bawaan (batas bawah dukungan)
├── AndroidManifest.xml                   # Izin, NLS, KeepAliveService, BootReceiver, ShizukuProvider
└── java/com/saquone/notificationlistener/
    ├── ListenerApp.kt                    # Container DI, schedulePeriodic, auto-apply Shizuku
    ├── MainActivity.kt & Navigation*.kt  # Navigation 3 + transisi M3 Shared Axis
    ├── data/
    │   ├── Catalog.kt                    # Sinkron GET /gateways + mergeCatalog non-destruktif
    │   ├── Db.kt                         # Room DB v3 (Event + GatewayEntity + migrasi)
    │   ├── Outbox.kt                     # Queue Room + Mutex + drain loop + OkHttp HMAC
    │   ├── Parse.kt                      # Regex parser nominal (format Rupiah & sen)
    │   └── Settings.kt                   # DataStore (endpoint, watched, keepAlive, shizukuAntiDoze)
    ├── service/
    │   ├── SaquoneNotificationListener.kt # NLS + WakeLock + direct flush + joinBodyText
    │   ├── KeepAliveService.kt           # FGS specialUse (WakeLock + WifiLock + watchdog 5m)
    │   └── BootReceiver.kt               # Auto-restore saat BOOT_COMPLETED & MY_PACKAGE_REPLACED
    ├── work/
    │   └── FlushWorker.kt                # WorkManager expedited + ForegroundInfo + retry backoff
    ├── util/
    │   ├── DeviceHealthChecks.kt         # Cek izin listener/baterai & intent OEM aman
    │   ├── DozeController.kt             # Kontrol `cmd deviceidle` via Shizuku 13.1.5
    │   ├── ListenerProbe.kt              # Self-test binding listener (ID 4711)
    │   └── OemGuidance.kt                # Panduan per-vendor + komponen Autostart
    └── ui/
        ├── StatusScreen.kt               # Kesehatan, Mode Siaga, Layar Siaga Gelap, Shizuku, Parser
        ├── DarkStandbyScreen.kt          # Layar hitam redup 1% (FLAG_KEEP_SCREEN_ON)
        ├── AppsScreen.kt                 # Toggle aplikasi gateway + pull-to-refresh katalog
        ├── LogsScreen.kt                 # Riwayat berpaginasi + ikon aplikasi + status verifikasi
        ├── SetupScreen.kt                # Konfigurasi URL endpoint & HMAC secret + tes koneksi
        ├── OemGuideScreen.kt             # WebView panduan dontkillmyapp.com
        └── ListenerViewModel.kt          # State UI & aksi (termasuk listener Shizuku)

scripts/
├── recon-mitra.sh                        # Inspeksi notifikasi & channel lewat ADB
├── standby-adb.sh                        # Matikan/pulihkan Doze & cek status siaga lewat ADB
└── test-receiver.py                      # Webhook receiver lokal + GET /gateways untuk uji cepat
```

---

## 🛠️ Kompilasi, Build & Pengujian

```bash
# Build APK Debug
./gradlew assembleDebug

# Build APK Release
./gradlew assembleRelease

# Jalankan seluruh Unit Tests (35 test / 7 suite)
./gradlew testDebugUnitTest
```

* **Persyaratan Build:** JDK 17, Android SDK (`minSdk 24`, `targetSdk 36`).
* **Teknologi:** Kotlin 2.3, Jetpack Compose Material 3, Navigation 3 (`androidx.navigation3`), Room DB, DataStore, WorkManager, OkHttp3, Kotlin Serialization, Shizuku API 13.1.5 (`dev.rikka.shizuku`).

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

### Skrip bantu & perintah ADB

| Skrip | Kegunaan |
|---|---|
| `scripts/recon-mitra.sh` | Membaca notifikasi langsung dari HP via ADB untuk menemukan package, teks, dan channel. Jalankan `--watch` lalu bayar QRIS. |
| `scripts/standby-adb.sh` | Mematikan Deep/Light Doze via ADB (`dumpsys deviceidle disable`), memastikan izin listener, serta mengecek status Doze, `KeepAliveService`, WakeLock/WifiLock, dan 5 event terakhir outbox. |
| `scripts/test-receiver.py` | Penerima webhook lokal + `GET /gateways`. Memverifikasi HMAC dan mem-parse nominal, tanpa perlu `qris-server`. |

```bash
# Pasang APK debug & aktifkan izin listener tanpa menyentuh layar HP
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell cmd notification allow_listener \
  com.saquone.notificationlistener/com.saquone.notificationlistener.service.SaquoneNotificationListener

# Mode siaga anti-Doze lewat ADB (ulangi bila HP restart)
./scripts/standby-adb.sh                  # matikan Doze + beri izin listener + cek status
./scripts/standby-adb.sh --status         # hanya cek status tanpa mengubah apa pun
./scripts/standby-adb.sh --restore-doze   # kembalikan Doze normal
```

> `settings put secure enabled_notification_listeners` **gagal** di Android 11+ dengan `SecurityException: WRITE_SECURE_SETTINGS` (terutama di Realme/ColorOS saat `persist.sys.permission.enable=true`). Pakai `cmd notification allow_listener` seperti di atas.

### Daftar Unit Test (7 suite / 35 test)

| Suite | Cakupan |
|---|---|
| `ParseAmountTest` | Normalisasi format nominal Rupiah & sen (8 test) |
| `NotifikasiNyataTest` | Mencocokkan pola asli `assets/gateways.json` terhadap fixture `notifikasi-nyata.json` (3 test) |
| `MergeCatalogTest` | Memastikan sinkron server tidak pernah menghapus gateway lokal (4 test) |
| `OutboxFlushTest` | Drain loop saat POST in-flight, `hasFailures` untuk retry, serialisasi `Mutex`, endpoint kosong (4 test) |
| `JoinBodyTextTest` | Deduplikasi `EXTRA_TEXT` dan `EXTRA_BIG_TEXT` termasuk pemotongan elipsis (6 test) |
| `BuildGatewayAppsTest` | Deduplikasi package ganda & prioritas gateway `verified` (7 test) |
| `DozeControllerTest` | Parsing output `cmd deviceidle enabled` untuk kontrol Shizuku (3 test) |

`NotifikasiNyataTest` membaca pola dari `app/src/main/assets/gateways.json` (katalog yang benar-benar dibundel ke APK) dan mencocokkannya dengan fixture `app/src/test/resources/notifikasi-nyata.json`. Fixture yang sama dipakai uji Worker Cloudflare, jadi parser APK dan server tidak bisa berbeda pendapat soal teks yang sama.

> Saat menerima notifikasi yang tidak terbaca, **jangan menebak pola**. Uji teks aslinya dulu lewat `POST /parse` dengan `package_name` (tidak menulis apa pun ke database), lalu tambahkan polanya ke katalog bersama teks itu sebagai kasus uji baru.

### Melihat isi outbox di HP

```bash
adb shell "run-as com.saquone.notificationlistener cat databases/listener.db"     > /tmp/evdb
adb shell "run-as com.saquone.notificationlistener cat databases/listener.db-wal" > /tmp/evdb-wal
sqlite3 /tmp/evdb "select id,pkg,status,amount,verified,chargeId,length(text),substr(text,1,45) from event order by id;"
```

Kolom `length(text)` adalah cara tercepat membuktikan deduplikasi bekerja: kalau teks tergabung dua kali, panjangnya persis dua kali lipat.

---

## 🔑 Hak Akses / Izin (Permissions)

| Izin / Komponen Android | Kegunaan & Alasan |
|---|---|
| `BIND_NOTIFICATION_LISTENER_SERVICE` | Membaca notifikasi dari aplikasi merchant |
| `INTERNET` | Mengirim data notifikasi ke endpoint server kamu |
| `WAKE_LOCK` | Menahan CPU sementara saat ingest/direct flush & pada `KeepAliveService` |
| `FOREGROUND_SERVICE` & `FOREGROUND_SERVICE_DATA_SYNC` | Memastikan pengiriman outbox `FlushWorker` bertahan saat layar mati di Android 11 ke bawah |
| `FOREGROUND_SERVICE_SPECIAL_USE` | Menjalankan `KeepAliveService` (Mode Siaga opsional) terus-menerus tanpa batas 6 jam `dataSync` di Android 15+ |
| `RECEIVE_BOOT_COMPLETED` | Memulihkan jadwal periodik, rebind listener, dan Mode Siaga setelah HP restart |
| `POST_NOTIFICATIONS` | Mengirim notifikasi tes mandiri (`ListenerProbe`) & notifikasi status layanan |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Mencegah sistem mematikan listener di latar belakang |
| `ShizukuProvider` *(opsional)* | Menghubungkan APK ke Shizuku bila user memasangnya untuk toggle **Anti-Doze (Shizuku)** |

* `QUERY_ALL_PACKAGES` **tidak digunakan**. Sebagai gantinya digunakan query intent `LAUNCHER` yang aman dan sesuai kebijakan Google Play Store / Android 11+.
* `WRITE_SECURE_SETTINGS` **tidak digunakan**.

---

## 📄 Lisensi

Proyek ini dirilis di bawah lisensi **[GNU General Public License v3.0 (GPL-3.0)](LICENSE)**.
Setiap modifikasi atau pendistribusian ulang wajib menyertakan kode sumber lengkap.
