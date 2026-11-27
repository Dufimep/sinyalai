# SinyalAI

[![Build](https://github.com/Dufimep/sinyalai/actions/workflows/build.yml/badge.svg)](https://github.com/Dufimep/sinyalai/actions/workflows/build.yml)
[![Release](https://img.shields.io/github/v/release/Dufimep/sinyalai?label=APK)](https://github.com/Dufimep/sinyalai/releases/latest)

Asisten Wi-Fi rumah untuk Android. Sambungkan HP ke Wi-Fi, SinyalAI mendeteksi
gateway dan router, membaca kondisi jaringan, lalu menjawab pertanyaan lewat AI.

**Fase 1: hanya baca.** Aplikasi tidak mengubah setting router. Semua data
jaringan dibaca dari HP dan halaman admin router milikmu sendiri.

---

## Unduh APK

APK dibuat otomatis oleh GitHub Actions:

**https://github.com/Dufimep/sinyalai/releases/latest**

Nama file: `SinyalAI-1.0.0.apk` (debug-signed, siap sideload).

### Pasang dari HP

1. Buka link release di browser HP.
2. Unduh `SinyalAI-1.0.0.apk`.
3. Buka file → izinkan **Install unknown apps** untuk browser.
4. Install.

Tidak butuh laptop, tidak butuh root.

---

## Alur pemakaian

1. **Sambungkan Wi-Fi.** SinyalAI menampilkan SSID, band 2.4/5 GHz, channel,
   kekuatan sinyal, IP HP, gateway, dan latensi.
2. **Deteksi router.** App mencoba `http://gateway` dan mengenali merek dari
   judul halaman, header server, dan nama field login.
3. **Masuk.** Password admin dipakai untuk membuka sesi lokal. Disimpan
   terenkripsi di Android Keystore, tidak pernah dikirim ke AI cloud.
4. **Dashboard.** Channel, DNS, perangkat terhubung, status WAN, dan tes
   kecepatan. Semua read-only.
5. **Tanya AI.** Agent lokal jalan tanpa API key. AI cloud opsional
   (OpenAI-compatible) dengan data yang sudah disanitasi.

---

## Fitur Fase 1

| Fitur | Status |
|---|---|
| Deteksi Wi-Fi, band, channel, RSSI, IP, gateway, DNS | ✅ |
| Deteksi merek router (ZTE, Huawei, TP-Link, Tenda, Xiaomi, ASUS, MikroTik, FiberHome, Nokia, OpenWrt) | ✅ best-effort |
| Login otomatis form admin (generic) | ✅ best-effort |
| Mode manual lewat WebView admin | ✅ |
| Dashboard read-only | ✅ |
| Baca status router: channel, DNS, WAN IP, uptime | ✅ bila halaman dikenali |
| Baca daftar perangkat (MAC + IP) | ✅ bila halaman dikenali |
| Scan channel 2.4/5 GHz + rekomendasi | ✅ butuh izin lokasi |
| Tes kecepatan unduh/unggah/ping (Cloudflare) | ✅ |
| Riwayat tes + perbandingan sebelum/sesudah | ✅ |
| AI lokal offline (bahasa Indonesia) | ✅ |
| AI cloud OpenAI-compatible + tool read-only | ✅ opsional |
| Password router terenkripsi (Android Keystore AES-GCM) | ✅ |
| Ubah setting router | ❌ Fase 2 |

---

## AI: lokal dan cloud

**Mode lokal (tanpa API key).** Pertanyaan seperti:

- “kenapa lemot?”
- “saran channel”
- “cek perangkat”
- “dns”
- “tes kecepatan”
- “router”

Jawaban disusun dari data nyata: sinyal, channel, jumlah perangkat, dan hasil
tes terakhir.

**Mode cloud (opsional).** Isi API key di **Pengaturan → AI cloud**
(OpenAI, OpenRouter, Groq, atau Ollama). Model boleh memanggil tool:

`get_network_status`, `scan_wifi`, `speed_test`, `get_router_status`, `list_devices`.

Semua tool hanya membaca. AI cloud **tidak** menerima password router, SSID,
atau MAC lengkap. Data yang dikirim: band, channel, RSSI, gateway, DNS, jumlah
perangkat, merek router, dan hasil tes.

---

## Keamanan & privasi

- Password router disimpan dengan **Android Keystore (AES-GCM)**.
- Tidak ada password di log, file repo, atau request AI.
- Tidak ada brute force, scan password default, atau akses ke router orang lain.
- Hanya untuk router yang kamu miliki dan jaringan lokalmu sendiri.
- Tombol **Lupakan router** menghapus kredensial dan kunci enkripsi.
- APK debug ditandatangani debug key; bukan untuk Play Store.

---

## Batasan (jujur)

- **Halaman admin router tidak standar.** Login otomatis adalah best-effort.
  Kalau gagal, tombol **Buka admin** membuka halaman asli router untuk login
  manual. Fase 1 tidak memaksa.
- **Sebagian router IndiHome mengunci menu** channel/DNS. App akan menampilkan
  data yang bisa dibaca dan menjelaskan batasannya.
- **Tidak bisa menambah kecepatan melebihi paket ISP.** Yang bisa diperbaiki:
  channel padat, band 2.4 vs 5 GHz, sinyal lemah, DNS lambat, dan perangkat
  yang terlalu banyak.
- **Tes kecepatan diukur dari HP**, bukan dari router. Hasil bisa dibatasi
  kemampuan Wi-Fi HP.
- **Android 10+ melarang app menyambungkan Wi-Fi otomatis.** App hanya bisa
  membuka panel Wi-Fi.
- **Scan Wi-Fi butuh izin lokasi** (aturan Android, bukan pilihan app).
- Deteksi merek/model berbasis halaman login; router dengan UI sangat kustom
  mungkin hanya terbaca sebagai “Generic”.

---

## Build sendiri

Butuh JDK 17 dan Android SDK 34.

```bash
git clone https://github.com/Dufimep/sinyalai
cd sinyalai
./gradlew :app:assembleDebug
```

APK ada di `app/build/outputs/apk/debug/app-debug.apk`.

CI: setiap push ke `main` membangun APK dan memperbarui Release `v1.0.0`
(`.github/workflows/build.yml`).

---

## Struktur

```
app/src/main/java/com/sinyalai/app/
  MainActivity.kt      Onboarding, deteksi, dashboard, login, speed test
  AgentActivity.kt     Chat AI lokal + cloud, tool loop
  SettingsActivity.kt  API key, router tersimpan, privasi
  RouterWebActivity.kt Halaman admin asli (fallback manual)
  Net.kt               Wi-Fi, gateway, DNS, latensi, scan channel
  SpeedTest.kt         Cloudflare unduh/unggah/ping
  RouterProbe.kt       Fingerprint + login + scrape status (read-only)
  LocalAgent.kt        Intent parser offline bahasa Indonesia
  CloudClient.kt       OpenAI-compatible HTTP
  Tools.kt             Tool read-only untuk AI cloud
  SecureStore.kt       Android Keystore AES-GCM
  Prefs.kt             Pengaturan + riwayat tes
  UI.kt                Helper dialog, toast, format
```

---

## Roadmap

- [ ] **Fase 2** — aksi aman: ganti channel, DNS, band, reboot + konfirmasi,
      backup konfigurasi, dan rollback otomatis.
- [ ] Adapter khusus per merek (ZTE F609/F670, Huawei HG8245, TP-Link Archer).
- [ ] Grafik riwayat kecepatan.
- [ ] Auto-tune: scan → terapkan channel → tes → rollback bila lebih buruk.
- [ ] Deteksi perangkat baru + notifikasi.
- [ ] Mode guest network.

---

## Lisensi

MIT. Proyek independen, tidak berafiliasi dengan pembuat router atau ISP mana pun.
Nama merek hanya dipakai untuk menjelaskan kompatibilitas.
