#!/usr/bin/env python3
"""Penerima webhook uji untuk Saquone Notification Listener.

Membuktikan tiga hal sekaligus, tanpa perlu qris-server:
  1. notifikasi benar-benar sampai dari HP ke Mac
  2. HMAC-SHA256 di header X-Signature cocok (kontrak di Outbox.kt)
  3. nominal bisa di-parse dari title+text dengan pola katalog

Jalankan:
    python3 scripts/test-receiver.py                 # secret kosong
    SECRET=rahasia python3 scripts/test-receiver.py  # dengan HMAC

Lalu di aplikasi, isi URL endpoint: http://<IP-Mac>:8080/notification
"""
import hashlib
import hmac
import json
import os
import re
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

SECRET = os.environ.get("SECRET", "")
PORT = int(os.environ.get("PORT", "8080"))

# Katalog yang dilayani di GET /gateways. Bentuknya harus sama dengan GatewayDto di Catalog.kt:
# key, label, packages, patterns, verified. Menambah entri di sini = menambah dukungan gateway
# TANPA rebuild APK — itulah gunanya endpoint ini.
GATEWAYS = [
    {
        "key": "mitra-bukalapak",
        "label": "Mitra Bukalapak",
        "packages": ["com.bukalapak.mitra"],
        "verified": False,
        # Diverifikasi terhadap teks notifikasi nyata (12 Des 2025):
        #   PEMBAYARAN: "Pembayaran transaksi INV-GR-00061CRKZ sebesar Rp1 berhasil diproses..."
        #   PROMO     : "...rebut kesempatan raih saldo Rp500.000!"
        #
        # Pola lebar (?i)Rp\s?([0-9.,]+) SALAH: ia menangkap Rp500.000 dari notifikasi
        # campaign dan melaporkannya sebagai pembayaran. Kata "sebesar" hanya muncul pada
        # notifikasi pembayaran, jadi ia yang dipakai sebagai jangkar.
        "patterns": [
            r"(?i)sebesar\s+Rp\s?([0-9.,]+)",
        ],
    },
]

# Pola sementara untuk com.bukalapak.mitra — lihat GATEWAYS di bawah.
PATTERNS = [
    r"(?i)sebesar\s+Rp\s?([0-9.,]+)",
]


def parse_amount(title: str, text: str):
    haystack = f"{title} {text}"
    for pattern in PATTERNS:
        m = re.search(pattern, haystack)
        if m:
            digits = re.sub(r"[.,\s]", "", m.group(1))
            try:
                value = int(digits)
            except ValueError:
                continue
            if value > 0:
                return value, pattern
    return None, None


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def do_GET(self):  # noqa: N802
        # Catalog.sync() memanggil GET <origin>/gateways, tempat <origin> diturunkan dari URL
        # endpoint notifikasi (lihat toGatewaysUrl di Catalog.kt).
        if self.path.rstrip("/").endswith("/gateways"):
            body = json.dumps(GATEWAYS).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            print(f"\nGET {self.path}  -> katalog {len(GATEWAYS)} gateway dilayani")
            return
        self._reply(404, {"error": "not found"})

    def do_POST(self):  # noqa: N802
        length = int(self.headers.get("Content-Length", 0))
        raw = self.rfile.read(length).decode("utf-8", "replace")
        sig = self.headers.get("X-Signature", "")

        print("\n" + "=" * 70)
        print(f"POST {self.path}  ({length} byte)")

        if SECRET:
            expected = hmac.new(SECRET.encode(), raw.encode(), hashlib.sha256).hexdigest()
            ok = hmac.compare_digest(expected, sig)
            print(f"HMAC   : {'COCOK' if ok else 'TIDAK COCOK'}")
            if not ok:
                print(f"  diterima : {sig or '(kosong)'}")
                print(f"  diharapkan: {expected}")
        else:
            print(f"HMAC   : dilewati (SECRET kosong), header={sig or '(kosong)'}")

        try:
            payload = json.loads(raw)
        except json.JSONDecodeError:
            print(f"BODY   : BUKAN JSON -> {raw[:200]}")
            self._reply(400, {"error": "invalid json"})
            return

        pkg = payload.get("package_name", "")
        title = payload.get("title", "")
        text = payload.get("text", "")
        posted_at = payload.get("posted_at")

        print(f"package: {pkg}")
        print(f"title  : {title!r}")
        print(f"text   : {text!r}")
        print(f"posted : {posted_at}")

        amount, pattern = parse_amount(title, text)
        if amount:
            print(f"nominal: Rp{amount:,}".replace(",", ".") + f"   (pola: {pattern})")
        else:
            print("nominal: TIDAK TERPARSE  <-- pola katalog perlu diperbaiki")

        self._reply(200, {"matched": bool(amount), "amount": amount, "verified": False})

    def _reply(self, code, obj):
        body = json.dumps(obj).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *args):
        pass  # jangan spam; kita cetak sendiri


if __name__ == "__main__":
    if not SECRET:
        print("PERINGATAN: SECRET kosong -> HMAC tidak diverifikasi")
    print(f"Mendengarkan di 0.0.0.0:{PORT}")
    print(f"  POST /notification  <- webhook notifikasi")
    print(f"  GET  /gateways      <- katalog ({len(GATEWAYS)} gateway)")
    print(f"Isi endpoint di aplikasi: http://<IP-Mac>:{PORT}/notification")
    try:
        # ThreadingHTTPServer, BUKAN HTTPServer: dengan HTTP/1.1 + keep-alive, satu koneksi
        # yang menganggur akan memblokir semua koneksi lain dan semuanya tampak "timeout".
        ThreadingHTTPServer(("0.0.0.0", PORT), Handler).serve_forever()
    except KeyboardInterrupt:
        print("\nberhenti")
        sys.exit(0)
