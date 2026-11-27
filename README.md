# SinyalAI

[![Build](https://github.com/Dufimep/sinyalai/actions/workflows/build.yml/badge.svg)](https://github.com/Dufimep/sinyalai/actions/workflows/build.yml)
[![Release](https://img.shields.io/github/v/release/Dufimep/sinyalai?label=APK)](https://github.com/Dufimep/sinyalai/releases/latest)

Asisten Wi-Fi rumah untuk Android. Sambungkan HP ke Wi-Fi, SinyalAI mendeteksi
gateway dan router, membaca kondisi jaringan, lalu menjawab pertanyaan lewat AI.

Mulai versi **1.1.0**, SinyalAI punya **Terminal router**: ketik perintah untuk
mengubah channel, DNS, password Wi-Fi, atau restart router. Setiap aksi tulis
meminta konfirmasi dan menyimpan backup lebih dulu. Versi **1.1.2** memperbaiki
login TP-Link Archer yang halamannya tidak punya form HTML (login LuCI/RSA),
mendeteksi ulang alamat router jika berubah, dan menampilkan jejak diagnosa
lewat perintah `debug`.

---

## Unduh APK

APK dibuat otomatis oleh GitHub Actions:

**https://github.com/Dufimep/sinyalai/releases/latest**

Nama file: `SinyalAI-1.1.2.apk` (debug-signed, siap sideload).

### Pasang dari HP

1. Buka link release di browser HP.
2. Unduh `SinyalAI-1.1.2.apk`.
3. Buka file → izinkan **Install unknown apps** untuk browser.
4. Install.

Tidak butuh laptop, tidak butuh root.

---

## Alur pemakaian

1. **Sambungkan Wi-Fi.** SinyalAI menampilkan SSID, band 2.4/5 GHz, channel,
   kekuatan sinyal, IP HP, gateway, dan latensi.
2. **Deteksi router.** App mencoba `http://gateway` dan mengenali merek dari
   judul halaman, header server, dan nama field login.
3. **Masuk.** Router yang hanya meminta password (misalnya TP-Link baru)
   didukung — field username otomatis disembunyikan. Password admin disimpan
   terenkripsi di Android Keystore dan tidak pernah dikirim ke AI cloud.
4. **Dashboard.** Channel, DNS, perangkat terhubung, status WAN, dan tes
   kecepatan.
5. **Terminal atau AI.** Buka **Terminal** untuk aksi router, atau **Buka AI**
   untuk bertanya dengan bahasa biasa.

---

## Terminal router

Buka dari kartu AI di dashboard atau ikon terminal di halaman Agent.

```
❯ help
❯ status
❯ scan
❯ speedtest
❯ login Nino123
❯ set channel 6
❯ set dns 1.1.1.1 1.0.0.1
❯ set password RahasiaBaru123
❯ backup
❯ rollback
❯ reboot
```

| Perintah | Fungsi |
|---|---|
| `help` | Daftar perintah |
| `status` | Sesi, channel, DNS, WAN IP, uptime, perangkat |
| `scan` | Pindai Wi-Fi sekitar + saran channel |
| `devices` | Daftar perangkat dari router |
| `speedtest` | Ukur unduh, unggah, ping |
| `login <password>` | Simpan login router (terenkripsi) |
| `debug` | Diagnosa router + jejak login terakhir |
| `set channel <n>` | Ubah channel 2.4 GHz (1-13) atau 5 GHz (36-165) |
| `set dns <utama> [kedua]` | Ubah DNS router |
| `set password <baru>` | Ganti password Wi-Fi (konfirmasi `UBAH`) |
| `backup` | Simpan channel & DNS saat ini |
| `rollback` | Kembalikan channel & DNS dari backup |
| `rollback password` | Kembalikan password Wi-Fi lama bila terbaca |
| `reboot` | Restart router |
| `ai <pertanyaan>` | Tanya asisten lokal |
| `clear` | Bersihkan layar |

Kalimat biasa juga dikenali untuk channel/DNS, misalnya `ganti channel ke 6`
atau `dns 1.1.1.1`. Tetap lewat konfirmasi yang sama.

**Alur konfirmasi.** Perintah tulis tidak langsung dijalankan. Terminal
menampilkan ringkasan, lalu kamu harus mengetik `ya` (atau `UBAH` untuk ganti
password). Ketik `batal` untuk membatalkan. Channel dan DNS otomatis membuat
backup sebelum diubah.

**Keamanan password.** Perintah `set password` tidak menampilkan password di
layar. Password admin router tetap terenkripsi dan tidak pernah masuk ke
percakapan AI cloud.

---

## Fitur

| Fitur | Status |
|---|---|
| Deteksi Wi-Fi, band, channel, RSSI, IP, gateway, DNS | ✅ |
| Deteksi merek router (ZTE, Huawei, TP-Link, Tenda, Xiaomi, ASUS, MikroTik, FiberHome, Nokia, OpenWrt) | ✅ best-effort |
| Login form admin generic | ✅ best-effort |
| Login password-only (tanpa username) | ✅ |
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
| Terminal perintah + konfirmasi | ✅ |
| Ubah channel & DNS | ✅ best-effort, TP-Link Archer |
| Ganti password Wi-Fi | ✅ best-effort, TP-Link Archer |
| Backup & rollback channel/DNS | ✅ |
| Reboot router | ✅ best-effort, TP-Link Archer |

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
tes terakhir. Kalau kamu mengetik pertanyaan biasa di Terminal, SinyalAI
menjawab lewat agen lokal ini.

**Mode cloud (opsional).** Isi API key di **Pengaturan → AI cloud**
(OpenAI, OpenRouter, Groq, atau Ollama). Model boleh memanggil tool:

`get_network_status`, `scan_wifi`, `speed_test`, `get_router_status`, `list_devices`.

Semua tool cloud hanya membaca. AI cloud **tidak** menerima password router,
SSID, atau MAC lengkap. Data yang dikirim: band, channel, RSSI, gateway, DNS,
jumlah perangkat, merek router, dan hasil tes. Perubahan setting tetap dilakukan
oleh kamu lewat Terminal.

---

## Keamanan & privasi

- Password router disimpan dengan **Android Keystore (AES-GCM)**.
- Tidak ada password di log, file repo, atau request AI.
- Tidak ada brute force, scan password default, atau akses ke router orang lain.
- Hanya untuk router yang kamu miliki dan jaringan lokalmu sendiri.
- Setiap aksi tulis minta konfirmasi eksplisit; tidak ada perubahan diam-diam.
- Tombol **Lupakan router** menghapus kredensial dan kunci enkripsi.
- APK debug ditandatangani debug key; bukan untuk Play Store.

---

## Batasan (jujur)

- **Aksi tulis masih best-effort dan hanya untuk TP-Link Archer.** Endpoint
  JSON/LuCI berbeda antar model dan versi firmware. Kalau router menolak,
  Terminal menampilkan panduan menu. Merek lain belum punya adapter tulis.
- **Belum diuji di semua model TP-Link.** Router kamu mungkin memakai field
  atau path yang berbeda. Selalu jalankan `backup` sebelum mengubah setting.
- **Ganti password Wi-Fi memutus semua perangkat.** Rollback password hanya
  tersedia kalau PSK lama bisa dibaca dari router (tidak disamarkan `****`).
- **Halaman admin router tidak standar.** Login otomatis adalah best-effort.
  Kalau gagal, tombol **Buka admin** membuka halaman asli router untuk login
  manual.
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

CI: setiap push ke `main` membangun APK dan memperbarui Release `v1.1.2`
(`.github/workflows/build.yml`).

---

## Struktur

```
app/src/main/java/com/sinyalai/app/
  MainActivity.kt      Onboarding, deteksi, dashboard, login, speed test
  AgentActivity.kt     Chat AI lokal + cloud, tool loop
  TerminalActivity.kt  Terminal perintah + konfirmasi aksi router
  SettingsActivity.kt  API key, router tersimpan, privasi
  RouterWebActivity.kt Halaman admin asli (fallback manual)
  Net.kt               Wi-Fi, gateway, DNS, latensi, scan channel
  SpeedTest.kt         Cloudflare unduh/unggah/ping
  RouterProbe.kt       Fingerprint + login + scrape status (read-only)
  RouterWriter.kt      Aksi tulis TP-Link, backup & rollback
  LocalAgent.kt        Intent parser offline bahasa Indonesia
  CloudClient.kt       OpenAI-compatible HTTP
  Tools.kt             Tool read-only untuk AI cloud
  SecureStore.kt       Android Keystore AES-GCM
  Prefs.kt             Pengaturan + riwayat tes + backup router
  UI.kt                Helper dialog, toast, format
```

---

## Roadmap

- [x] **Fase 2** — ganti channel, DNS, password, reboot + konfirmasi,
      backup konfigurasi, dan rollback.
- [ ] Adapter tulis khusus ZTE F609/F670 dan Huawei HG8245.
- [ ] Grafik riwayat kecepatan.
- [ ] Auto-tune: scan → terapkan channel → tes → rollback bila lebih buruk.
- [ ] Deteksi perangkat baru + notifikasi.
- [ ] Mode guest network.

---

## Lisensi

MIT. Proyek independen, tidak berafiliasi dengan pembuat router atau ISP mana pun.
Nama merek hanya dipakai untuk menjelaskan kompatibilitas.
