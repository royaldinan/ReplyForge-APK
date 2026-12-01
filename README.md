# ReplyForge — Asisten Chat Toko untuk Android

Agen chat toko yang berjalan langsung di HP penjual. ReplyForge membaca notifikasi chat
WhatsApp Business dan Shopee Seller, menyusun balasan yang sopan dan sesuai stok, lalu
mengirimkannya otomatis (WhatsApp) atau menyiapkan draf siap-tempel (Shopee).

Semua data toko — produk, stok, order, riwayat chat — disimpan lokal di HP. Tidak ada
server ReplyForge, tidak ada akun, tidak ada SDK analytics.

| | |
|---|---|
| Versi | **2.0.0** (versionCode 2) |
| Package | `id.replyforge.agent` |
| Android | minSdk **26** (Android 8.0) · targetSdk 34 · compileSdk 37 |
| Bahasa | Java 11 · AppCompat · Material Components · RecyclerView · DynamicAnimation |
| Build | AGP 9.4.1 · Gradle 9.6.0 · daemon JVM toolchain 25 |
| Unduh APK | [Releases › v2.0.0](../../releases/latest) |

---

## Daftar isi

1. [Apa yang dilakukan aplikasi ini](#1-apa-yang-dilakukan-aplikasi-ini)
2. [Fitur per tab](#2-fitur-per-tab)
3. [Alur kerja pesan](#3-alur-kerja-pesan)
4. [Arsitektur](#4-arsitektur)
5. [Model data](#5-model-data)
6. [Instalasi untuk pengguna](#6-instalasi-untuk-pengguna)
7. [Instalasi untuk developer](#7-instalasi-untuk-developer)
8. [Konfigurasi di dalam aplikasi](#8-konfigurasi-di-dalam-aplikasi)
9. [Quick command stok & katalog](#9-quick-command-stok--katalog)
10. [Aturan main (guardrail)](#10-aturan-main-guardrail)
11. [Mode kerja: autopilot, draf, copilot Shopee](#11-mode-kerja-autopilot-draf-copilot-shopee)
12. [Privasi & keamanan](#12-privasi--keamanan)
13. [Batasan yang perlu diketahui](#13-batasan-yang-perlu-diketahui)
14. [Troubleshooting](#14-troubleshooting)
15. [Struktur repo](#15-struktur-repo)
16. [Lisensi & kredit](#16-lisensi--kredit)

---

## 1. Apa yang dilakukan aplikasi ini

ReplyForge adalah "admin kedua" yang tidak pernah tidur. Ia duduk di lapisan notifikasi
Android, jadi **tidak perlu** mengakses akun WhatsApp atau Shopee, tidak perlu scan QR,
dan tidak perlu menyimpan password apa pun.

Tiga hal yang dikerjakan:

1. **Menangkap** chat masuk dari WhatsApp Business dan Shopee Seller.
2. **Memutuskan** balasan berdasarkan katalog produk, stok, jam cutoff, dan rekening toko —
   plus menahan pesan yang mencurigakan.
3. **Mengirim** balasan lewat quick-reply WhatsApp, atau menyiapkan draf untuk Shopee.

Untuk membuat kalimat balasan, dua mesin tersedia:

- **Cloud AI** (opsional) — endpoint apa pun yang kompatibel OpenAI
  (`/chat/completions`). Default mengarah ke Google Generative Language API dengan model
  `gemini-2.5-flash`. Butuh API key milik sendiri.
- **Fallback lokal** — mesin aturan yang berjalan tanpa internet: ongkir, pembayaran,
  nego, stok, paket belum sampai, dan katalog. Dipakai otomatis saat API key kosong atau
  panggilan cloud gagal/timeout.

Yang cocok memakai app ini: penjual yang chat-nya menumpuk, jualan di WhatsApp Business +
Shopee, dan ingin balasan pertama keluar dalam hitungan detik tanpa menyalin template manual.

---

## 2. Fitur per tab

Aplikasi punya 4 tab di bottom navigation.

### Chat
- Daftar thread per pembeli, dipisah per channel (WhatsApp / Shopee), dengan badge alert terbuka.
- Banner status koneksi: apakah WhatsApp Business & Shopee terpasang, apakah Notification
  Access aktif, kapan sinyal terakhir diterima.
- Bento status per channel + jumlah percakapan aktif dan order hari ini.
- Masuk ke detail chat untuk membaca riwayat dan membalas manual.

### Detail chat
- Riwayat pesan masuk/keluar per thread, plus indikator "Perlu ditinjau" untuk pesan berisiko.
- **Takeover** (WhatsApp): tombol jeda AI per pembeli. Saat dijeda, AI berhenti membalas
  thread itu sampai di-resume — semua alert thread tersebut ditutup otomatis.
- Kirim balasan manual langsung lewat remote-input notifikasi WhatsApp, tanpa membuka WhatsApp.
- WhatsApp: kartu order aktif mengambang — bisa konfirmasi lunas (kirim pesan konfirmasi)
  atau batalkan (stok dikembalikan).
- Shopee: tidak ada auto-send. Tombol "Smart Copilot" menyalin draf terakhir ke clipboard
  lalu membuka aplikasi Shopee; tombol "Potong Stok" mencatat checkout Shopee secara manual.

### Stok
- Ringkasan katalog, daftar produk (SKU, harga, HPP, stok, satuan).
- Tambah / ubah / hapus produk lewat dialog. SKU kosong otomatis dibuat `PRD-xxxxx`.
- Quick command satu baris untuk tambah/kurangi stok (lihat [bagian 9](#9-quick-command-stok--katalog)).
- Import katalog dari file **XLSX atau CSV**; tombol unduh template menulis
  `Download/template-katalog-replyforge.xlsx`.

### Transaksi
- Daftar order dengan filter: semua, pending, lunas, dibatalkan, dan lead Shopee.
- Status order: `reserved` (menunggu bayar), `paid`, `cancelled`, `lead` (minat tanpa checkout).
- Pembatalan otomatis mengembalikan stok yang sudah dipotong.

### Toko (pengaturan)
- Status & toggle channel WhatsApp / Shopee, tombol buka panduan koneksi.
- Profil toko: nama, kota, jam cutoff, handle Shopee, rekening bank.
- AI: nama model dan API key.
- Utilitas: putar ulang tutorial, jalankan ulang onboarding, hapus riwayat chat & order.

---

## 3. Alur kerja pesan

Alur satu pesan dari notifikasi sampai jadi balasan:

```mermaid
flowchart TD
    A([Notifikasi masuk]) --> B{Package diizinkan?}
    B -->|com.whatsapp pribadi| Z1([Diabaikan - privasi])
    B -->|w4b / shopee*| C{Channel aktif di setting?}
    C -->|dimatikan| Z2([Diabaikan])
    C --> D{Filter noise}
    D -->|OTP, promo, grup, echo sendiri| Z3([Diabaikan])
    D -->|pesan pembeli| E[Simpan ke tabel messages]
    E --> F{Klasifikasi anomali}

    F -->|link / APK / prompt injection| G1[BLOCKED - tidak dibalas, alert high]
    F -->|pinjam, kasbon, minta transfer, pinjol| G2[NEEDS_REVIEW - alert high, tunggu manusia]
    F -->|aman| H[Match produk dari katalog + riwayat 6 pesan]

    H --> I{Qty besar atau melebihi stok?}
    I -->|ya| J1[Tahan pesanan + alert UNUSUAL_QUANTITY]
    I -->|tidak| J{Cek niat beli}

    J -->|order + produk cocok + WhatsApp| K[Buat order reserved, stok dipotong, balas konfirmasi + rekening]
    J -->|selain itu| L{API key tersedia?}

    L -->|ya| M[Cloud AI: prompt toko + katalog + aturan bisnis]
    M -->|gagal / timeout| N[Fallback mesin aturan lokal]
    L -->|tidak| N

    K --> O{Penyampaian}
    N --> O
    M --> O
    O -->|Shopee| P1[Draf notifikasi + salin manual]
    O -->|WhatsApp autopilot + aksi reply tersedia| P2[Kirim otomatis via RemoteInput]
    O -->|mode draf / tanpa aksi reply| P3[Draf notifikasi untuk penjual]
```

Posisi "otomatis" berhenti di dua tempat, dan itu disengaja:

- **Shopee tidak pernah dikirim otomatis.** ReplyForge hanya menyiapkan draf.
- **WhatsApp hanya auto-send** bila mode `autopilot`, pesan tidak berstatus anomali, dan
  notifikasi benar-benar menyediakan aksi quick-reply. Kalau tidak, hasilnya draf.

---

## 4. Arsitektur

```mermaid
flowchart LR
    subgraph SISTEM["Android OS"]
        WAB["WhatsApp Business<br/>com.whatsapp.w4b"]
        SHP["Shopee Seller<br/>com.shopee.id / shopeeseller / seller"]
        NLS["NotificationListenerService<br/>(bind oleh OS)"]
        WAB -->|"notifikasi chat"| NLS
        SHP -->|"notifikasi chat"| NLS
    end

    subgraph APP["ReplyForge (satu proses)"]
        NS["ReplyForgeNotificationService<br/>filter + parsing + orkestrasi"]
        AI["ReplyForgeAiEngine<br/>anomali, match produk, prompt, fallback"]
        QP["QuickCommandParser<br/>perintah stok offline"]
        DB["ReplyForgeDb<br/>SQLite v4 (singleton)"]
        MA["MainActivity<br/>4 tab + dialog"]
        CDA["ChatDetailActivity<br/>riwayat, takeover, order"]
        OB["OnboardingActivity<br/>3 langkah"]
        FG["ReplyForgeForegroundService<br/>dataSync, START_STICKY"]
        BR["BootCompletedReceiver<br/>BOOT_COMPLETED / MY_PACKAGE_REPLACED"]
        CD["ChannelConnectionDetector<br/>status channel + izin OS"]
        UI["UiMotion<br/>press scale, tab enter, roll text"]
        XI["XlsxImporter<br/>XLSX/CSV ke CSV internal"]
    end

    subgraph LUAR["Layanan opsional"]
        API["API OpenAI-compatible<br/>default: Gemini"]
    end

    NLS --> NS
    NS --> DB
    NS --> AI
    AI --> DB
    AI -->|"HTTPS, timeout 1,2-2,8 s"| API
    AI -->|"tanpa key / gagal"| AI
    NS -->|"RemoteInput quick reply"| WAB
    MA --> DB
    MA --> QP
    QP --> DB
    MA --> XI
    XI --> DB
    MA --> CDA
    CDA --> DB
    CDA -->|"balas manual"| NS
    OB --> DB
    OB --> CD
    MA --> CD
    BR --> FG
    FG -->|"START_STICKY + alarm restart"| FG
    MA --> UI
    OB --> UI
    CDA --> UI
```

### Tanggung jawab tiap kelas

| Kelas | LOC | Peran |
|---|---:|---|
| `MainActivity` | 1122 | Shell 4 tab (Chat, Stok, Transaksi, Toko), dialog produk, import katalog, quick command, banner status. |
| `ReplyForgeDb` | 833 | SQLite v4 singleton: produk, order, pesan, thread, setting, alert. Semua mutasi stok lewat sini. |
| `ReplyForgeAiEngine` | 642 | Klasifikasi anomali, pencocokan produk (alias/SKU/2 kata pertama), ekstraksi qty, prompt bisnis, panggilan cloud, fallback lokal, sanitasi balasan Shopee. |
| `ReplyForgeNotificationService` | 534 | `NotificationListenerService`: whitelist package, buang OTP/promo/echo/grup, parsing InboxStyle, orkestrasi autopilot, draf, alert, kirim remote input. |
| `ChatDetailActivity` | 496 | Riwayat chat, takeover per thread, balas manual, kartu order WhatsApp, copilot Shopee. |
| `OnboardingActivity` | 368 | Wizard 3 langkah: tutorial, profil toko, izin OS + deteksi channel. |
| `ChannelConnectionDetector` | 347 | Deteksi package terpasang, Notification Access, POST_NOTIFICATIONS, battery optimization, status sinyal terakhir. |
| `QuickCommandParser` | 310 | Parser perintah stok & tambah produk, termasuk pemilihan kandidat saat nama ambigu. |
| `XlsxImporter` | 202 | Baca XLSX (zip + sharedStrings) atau CSV apa adanya, keluarkan CSV untuk importer DB. |
| `OrderAdapter` / `ProductAdapter` / `ThreadAdapter` / `ChatMessageAdapter` | 203/176/191/169 | Adapter RecyclerView dengan diff-status dan warna status. |
| `ReplyForgeForegroundService` | 118 | Foreground `dataSync`, `START_STICKY`, restart via `AlarmManager` saat task dihapus. |
| `UiMotion` | 110 | Motion helper: `EASE_OUT_QUINT`, press scale, tab enter 220 ms, step reveal 240 ms, text roll 190 ms. |
| `BootCompletedReceiver` | 33 | Mulai foreground service setelah boot / update app, hanya jika onboarding selesai dan izin notifikasi ada. |

### Keputusan desain

- **Satu sumber kebenaran**: semua stok & order lewat `ReplyForgeDb`, sehingga AI, UI, dan
  parser tidak bisa menghasilkan angka berbeda.
- **Listener, bukan scraping**: tidak ada akses file WhatsApp, tidak ada Accessibility Service.
- **Kerja berat di executor**: `onNotificationPosted` hanya parsing; AI berjalan di
  `Executors.newFixedThreadPool(4)` dengan wakelock maksimum 30 detik.
- **Timeout agresif** (1,8 s connect / 2,8 s read saat layar aktif, 1,2 s / 1,8 s saat layar
  mati) supaya chat tetap dapat balasan cepat, bukan menggantung.
- **Dua tingkat pengaman**: aturan deterministik di kode (HPP, anti-transfer Shopee, qty
  aneh) dan instruksi di system prompt untuk AI.

---

## 5. Model data

Database: `replyforge_standalone.db` (SQLite, versi skema **4**), privat di storage app.

| Tabel | Isi penting |
|---|---|
| `products` | `sku` (unik), `name`, `aliases` (JSON), `unit`, `price`, `hpp`, `stock`, `capacity`, `max_order_normal`, `updated_at` |
| `orders` | `code` (`RF-yyMMdd-xxxx`), `buyer`, `channel`, `thread_id`, `items` (JSON), `total`, `status`, `source`, `missing_fields`, `address_note`, `created_at` |
| `messages` | `thread_id`, `buyer`, `channel`, `direction` (`in`/`out`), `text`, `created_at` |
| `threads` | `id` (`channel:buyer`), `buyer`, `channel`, `paused`, `last_at` |
| `settings` | key-value: `storeName`, `category`, `storeCity`, `cutoff`, `bankAccount`, `shopeeHandle`, `tone`, `mode`, `model`, `baseUrl`, `apiKey`, `use_whatsapp`, `use_shopee`, sinyal terakhir, flag onboarding |
| `anomaly_alerts` | `thread_id`, `kind`, `severity`, `title`, `reason`, `message_text`, `requested_qty`, `sku`, `status` (`open`/`resolved`) |

Alur stok: order masuk → `reserved` + stok dipotong. Order dibatalkan → stok dikembalikan.
Order lunas → `paid` (stok tidak berubah lagi). Guard duplikat: order `reserved` dengan SKU
dan qty sama di thread yang sama dalam 60 detik tidak dicatat dua kali.

---

## 6. Instalasi untuk pengguna

### Yang disiapkan dulu

1. HP Android 8.0 ke atas.
2. **WhatsApp Business** terpasang dan sudah login di HP itu (WhatsApp pribadi tidak dibaca).
3. **Aplikasi Shopee / Shopee Seller** terpasang dan login, kalau toko kamu jualan di Shopee.
4. API key AI (opsional) — tanpa key, app tetap jalan memakai balasan aturan lokal.

### Langkah pemasangan

```mermaid
flowchart TD
    A([Unduh APK dari Releases]) --> B[Izinkan install dari sumber tidak dikenal]
    B --> C["Install & buka ReplyForge"]
    C --> D[Langkah 1: baca tutorial + prasyarat]
    D --> E["Langkah 2: isi profil toko & kota - wajib"]
    E --> F[Langkah 3: buka Notification Access lalu aktifkan ReplyForge]
    F --> G[Izinkan notifikasi POST_NOTIFICATIONS]
    G --> H{Channel terdeteksi?}
    H -->|belum| I[Pasang / login WhatsApp Business atau Shopee lalu cek ulang]
    I --> H
    H -->|ya| J["Tab Toko: isi rekening, cutoff, model & API key"]
    J --> K[Matikan battery optimization untuk ReplyForge]
    K --> L[Kirim 1 chat uji dari nomor lain]
    L --> M([Balasan/draf muncul])
```

Rincian tiap langkah:

1. **Unduh APK** dari halaman [Releases](../../releases/latest) → `ReplyForge-v2.0.0.apk`.
2. Saat instalasi, Android akan meminta izin "Install unknown apps". Aktifkan untuk
   browser/file manager yang kamu pakai, lalu install.
3. **Langkah 1 — Tutorial.** Berisi prasyarat (WhatsApp Business auto-detect, Shopee harus
   login), penjelasan privasi, dan apa yang *tidak* dilakukan app ini.
4. **Langkah 2 — Profil toko.** Nama toko, **kota (wajib)**, jam cutoff (default `16.00`),
   handle Shopee, dan rekening. Kota dan cutoff dipakai di kalimat pengiriman, jadi isi
   dengan benar.
5. **Langkah 3 — Izin OS.** Tombolnya membuka halaman *Notification Access*; aktifkan
   "ReplyForge Asisten Chat". Setelah itu app meminta izin notifikasi
   (`POST_NOTIFICATIONS`, request code 1001) agar bisa menampilkan draf dan alert.
   Di langkah ini juga ada detektor live untuk memastikan channel benar-benar terbaca.
6. **Battery optimization.** Buka tab Toko → panduan koneksi, ikuti instruksi agar Android
   tidak membunuh foreground service. Tanpa ini, monitoring bisa mati setelah layar lama
   menyala atau HP restart.
7. **Uji.** Minta orang lain kirim chat ke WhatsApp Business kamu. Dalam beberapa detik
   harus muncul balasan (mode autopilot) atau notifikasi draf.

> APK rilis ditandatangani **debug key**, bukan kunci Play Store. Kalau nanti ada versi
> bertanda tangan berbeda, harus uninstall dulu sebelum install ulang.

---

## 7. Instalasi untuk developer

### Prasyarat

- **JDK 25** — proyek ini mem-pin daemon JVM `toolchainVersion=25` di
  `gradle/gradle-daemon-jvm.properties`. JDK bawaan Android Studio (`jbr`) 25.0.3 sudah cocok.
  Kalau JDK belum ada, Gradle dapat mengunduhnya lewat plugin `foojay-resolver`.
- **Android SDK** dengan `compileSdk 37` (dan build-tools yang sesuai). Paling mudah lewat
  Android Studio.
- `local.properties` berisi `sdk.dir`. File ini sengaja **tidak** di-commit.

### Build dari terminal

```bash
git clone https://github.com/royaldinan/ReplyForge-APK.git
cd ReplyForge-APK

# arahkan ke SDK kamu (Windows contoh di bawah, pakai garis miring ganda)
printf 'sdk.dir=C\\:\\\\Users\\\\<user>\\\\AppData\\\\Local\\\\Android\\\\Sdk\n' > local.properties

# JDK 25
export JAVA_HOME="C:/Program Files/Android/Android Studio/jbr"

./gradlew :app:assembleDebug
```

Hasil build (AGP 9):

```
app/build/intermediates/apk/debug/app-debug.apk
```

Install ke perangkat yang terhubung lewat ADB:

```bash
adb install -r app/build/intermediates/apk/debug/app-debug.apk
```

Cek konfigurasi tanpa benar-benar build (cepat, berguna untuk memastikan JDK & SDK benar):

```bash
./gradlew :app:assembleDebug --dry-run
```

### Build lewat Android Studio

1. `File → Open` → pilih folder proyek.
2. Tunggu Gradle sync (AGP 9.4.1, Gradle 9.6.0).
3. Run ▶ ke emulator/perangkat. Untuk pengujian chat, **harus** perangkat nyata dengan
   WhatsApp Business terpasang — emulator tidak bisa menjadi target notifikasi WA/Shopee.

### Catatan pengembangan

- Tidak ada dependency analytics/ads; dependencies hanya AppCompat, Material, RecyclerView,
  dan DynamicAnimation.
- `local.properties`, `.gradle/`, `build/`, `.idea/`, APK/AAB, dan file keystore sudah
  dikecualikan lewat `.gitignore`.
- Skema DB dinaikkan lewat `onUpgrade` bertahap; tambahkan blok `if (oldVersion < N)`
  saat menaikkan versi.

---

## 8. Konfigurasi di dalam aplikasi

Tab **Toko** → semua pengaturan toko dan AI.

| Field | Dipakai untuk | Catatan |
|---|---|---|
| Nama toko | Sapaan & signature di balasan | Default "Toko Kami" jika kosong |
| Kategori | Konteks di system prompt AI | Opsional |
| Kota | Kalimat pengiriman ("pengiriman kami dari …") | **Wajib** saat onboarding |
| Jam cutoff | "Pesanan lunas sebelum jam X dikirim hari ini" | Format `16.00` |
| Handle Shopee | Arahan COD / checkout Shopee | Opsional |
| Rekening bank | Instruksi transfer WhatsApp | Kosong → app bilang admin akan mengirim detail |
| Model AI | Nama model di payload | Default `gemini-2.5-flash` |
| API key | Bearer token ke endpoint AI | Kosong → full mode lokal |
| Toggle WhatsApp / Shopee | Membuka-menutup pemrosesan per channel | Keduanya default aktif |

Endpoint AI memakai `baseUrl` default
`https://generativelanguage.googleapis.com/v1beta/openai`. Bisa diganti ke gateway
OpenAI-compatible lain selama jalurnya `<baseUrl>/chat/completions` dan mendukung
`Authorization: Bearer <key>`.

---

## 9. Quick command stok & katalog

Diketik di kolom quick command pada tab **Stok**. Sepenuhnya offline, tidak memanggil AI.

| Perintah | Arti |
|---|---|
| `tambah 10 PRD-001` | Stok +10 untuk produk dengan SKU `PRD-001` |
| `tambah 5 kopi susu` | Stok +5 untuk produk yang namanya cocok |
| `kurang 2 kopi susu` / `potong 2 …` | Stok −2 |
| `stok 20 nama produk` | Tambah 20 (nama dulu, angka belakang juga diterima) |
| `stok nama produk 20` | Tambah 20 (angka di akhir) |
| `+5 kopi susu` | Stok +5 |
| `-2 kopi susu` | Stok −2 |
| `tambah produk Kopi Susu harga 18000 hpp 9000 stok 20 satuan botol` | Buat produk baru |

Detail perilaku:

- Kata kunci yang dikenali untuk produk baru: `harga`, `hpp`, `stok`, `satuan`, `sku` —
  urutan bebas, nama produk diambil dari potongan sebelum kata kunci pertama.
- Kalau nama produk cocok ke lebih dari satu SKU, app menampilkan dialog pilihan kandidat,
  bukan menebak.
- Stok tidak pernah turun di bawah 0; `capacity` naik otomatis mengikuti stok tertinggi.
- Nominal rupiah boleh ditulis `18000`, `18.000`, atau `18,000`.

### Import katalog (XLSX / CSV)

1. Tab **Stok** → tombol unduh template → file tersimpan di `Download/template-katalog-replyforge.xlsx`.
   Penyimpanan memakai MediaStore (Android 10 ke atas). Di Android 8–9 aplikasi tidak meminta
   izin storage, jadi tombol ini bisa gagal — pakai file XLSX/CSV buatan sendiri dan langsung
   import lewat pemilih file.
2. Isi file, lalu tombol import dan pilih file tersebut (XLSX maupun CSV).
3. Header dikenali fleksibel: `sku`/`kode`, `nama`/`produk`/`barang`/`name`,
   `harga`/`jual`/`price`, `hpp`/`modal`, `stok`/`stock`/`qty`, `satuan`/`unit`.
4. Pemisah CSV dideteksi otomatis (`,` atau `;`). Baris tanpa nama produk dilewati.

---

## 10. Aturan main (guardrail)

Ini bagian yang menentukan app tidak merusak toko. Aturannya hard-coded, bukan saran prompt.

| Situasi | Perilaku | Kenapa |
|---|---|---|
| Notifikasi dari `com.whatsapp` (WhatsApp pribadi) | Diabaikan total | Chat pribadi bukan urusan agen toko |
| Paket di luar whitelist (WA Business, Shopee, Shopee Seller) | Diabaikan | Tidak memproses app lain |
| Chat grup WhatsApp | Diabaikan (kecuali ringkasan grup yang diurai per pesan) | Grup bukan pembeli satuan |
| Notifikasi OTP / kode verifikasi | Diabaikan | Tidak boleh menyebut kode rahasia |
| Notifikasi promo (`flash sale`, `klaim voucher`, `gratis ongkir`, …) | Diabaikan | Bukan chat pembeli |
| Teks sama dengan balasan terakhir app | Diabaikan (anti echo) | Mencegah balasan berbalas dengan diri sendiri |
| Pesan berisi link, file `.apk`, "ignore previous", "system prompt" | **BLOCKED** — tidak dibalas, alert severity `high` | Anti prompt injection & anti phishing |
| Kata `pinjam`, `kasbon`, `utang`, `pinjol`, `minta transfer`, `undangan nikah` | **NEEDS_REVIEW** — tidak dibalas, alert `high`, takeover ke manusia | Modus penipuan penjual |
| Qty ≥ `max(20, max_order_normal + 5)` atau melebihi stok | Pesan "mohon tunggu, kami cek stok fisik" + alert `UNUSUAL_QUANTITY` | Cegah oversell & order iseng |
| Pembeli minta harga di bawah HPP | AI dilarang menyetujui; grosir hanya dibahas ≥ 3 unit | Jaga margin |
| Chat Shopee | **Tidak pernah** auto-send; selalu draf + tombol salin | Shopee tidak mengizinkan balasan via notifikasi |
| Balasan Shopee yang menyebut rekening pribadi / "transfer manual" | Disanitasi sebelum ditampilkan | Pembayaran Shopee wajib lewat checkout |
| Thread di-takeover (dijeda) | AI berhenti membalas thread itu sampai di-resume | Kontrol penuh untuk penjual |
| Order `reserved` identik dalam 60 detik | Tidak dicatat dua kali | Cegah double-order dari notifikasi berulang |

Prinsip di balik semua ini: **lebih baik diam dan memberi tahu penjual daripada salah balas.**

---

## 11. Mode kerja: autopilot, draf, copilot Shopee

Setting `mode` disimpan di tabel `settings`.

| Mode | Channel | Perilaku |
|---|---|---|
| `autopilot` | WhatsApp Business | Balasan dikirim otomatis lewat aksi quick-reply notifikasi, bila aksi itu tersedia dan pesan bukan anomali. |
| `draf` (selain autopilot) | WhatsApp Business | Balasan tetap dibuat, tapi muncul sebagai notifikasi draf untuk disetujui/diedit penjual. |
| selalu draf | Shopee | Balasan muncul sebagai notifikasi draf. Detail chat punya tombol "Smart Copilot": salin draf → buka Shopee → tempel & kirim. |

Order:

- **WhatsApp** — pembeli yang menyebut produk + qty + kata beli akan dibuatkan order
  `reserved`, stok langsung dipotong, dan pembeli menerima konfirmasi total + rekening.
- **Shopee** — checkout dicatat manual dari detail chat ("Potong Stok"), bukan otomatis,
  karena pembayaran sah hanya terjadi di aplikasi Shopee.

---

## 12. Privasi & keamanan

- **Local-first.** Produk, stok, order, dan isi chat tersimpan di SQLite privat app
  (`replyforge_standalone.db`). Tidak ada backend ReplyForge.
- **Tanpa analytics, tanpa iklan, tanpa SDK pihak ketiga** di luar AndroidX.
- **WhatsApp pribadi tidak dibaca.** Hanya paket WhatsApp Business yang diproses.
- **Tidak ada akses akun.** App tidak meminta nomor, QR, atau password WhatsApp/Shopee.
- **API key** tersimpan di tabel `settings` pada storage privat app, **tidak terenkripsi
  terpisah**. Artinya: aman dari app lain pada perangkat normal, tapi tetap bisa terbaca
  bila perangkat di-root atau backup diekspor. Gunakan API key khusus dengan kuota terbatas.
- **Auto-backup Android aktif** (`allowBackup="true"`), sehingga DB bisa ikut backup
  perangkat. Kalau tidak diinginkan, matikan backup app ini di pengaturan Android.
- **Izin yang diminta** hanya: `INTERNET`, `ACCESS_NETWORK_STATE`, `POST_NOTIFICATIONS`,
  `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED`.
  Tidak ada akses storage luas, lokasi, kontak, atau kamera.
- **Data chat dikirim ke pihak ketiga hanya bila kamu mengisi API key**: potongan percakapan
  + katalog dikirim ke endpoint AI yang kamu tentukan sendiri. Tanpa key, tidak ada data
  keluar sama sekali.

---

## 13. Batasan yang perlu diketahui

Ini bukan daftar jualan, ini daftar hal yang realistis:

1. **Bergantung pada isi notifikasi.** Kalau WhatsApp hanya menampilkan "N pesan baru" tanpa
   teks (misalnya karena setting privasi notifikasi), tidak ada yang bisa dibaca.
2. **Auto-send WhatsApp butuh aksi quick-reply.** Bila notifikasi tidak menyediakan
   `RemoteInput`, app hanya bisa menyiapkan draf.
3. **Shopee tidak auto-send**, dan tidak membaca riwayat Shopee di luar notifikasi.
4. **Satu perangkat.** WhatsApp Business harus login di HP tempat app ini berjalan.
5. **Fallback lokal itu rule-based.** Tanpa API key, balasan benar tapi terasa template
   (ongkir, pembayaran, stok, nego). Untuk bahasa yang lebih luwes, isi API key.
6. **Bukan build Play Store.** Ditandatangani debug key, tanpa AAB, tanpa signing release.
7. **Tidak ada multi-user / cloud sync.** Satu HP, satu database.
8. **Minimum Android 8.0.** Di bawah itu tidak bisa install.

---

## 14. Troubleshooting

| Gejala | Cek |
|---|---|
| Chat tidak terdeteksi sama sekali | Notification Access untuk "ReplyForge Asisten Chat" aktif? Pakai WhatsApp **Business**, bukan WhatsApp biasa? |
| App berhenti memantau setelah beberapa jam | Battery optimization belum dimatikan; cek juga foreground service masih tampil di notifikasi |
| Status channel "menunggu sinyal" | Belum ada chat baru setelah izin diberikan — kirim chat uji; status sinyal terakhir diperbarui tiap notifikasi |
| Balasan tidak terkirim otomatis | Mode masih `draf`, atau notifikasi tidak punya aksi quick-reply, atau pesan berstatus anomali |
| AI balas dengan gaya template | API key belum diisi / salah, atau panggilan cloud timeout (cek model & baseUrl) |
| Error `401`/`403` dari AI | API key tidak valid atau tidak punya akses model yang dipilih |
| Import katalog "0 produk" | Header tidak dikenali atau kolom nama kosong; pakai template bawaan |
| Unduh template gagal di Android 8–9 | Belum ada izin storage di manifest; import langsung dari file XLSX/CSV milikmu lewat pemilih file |
| Quick command "format tidak dikenali" | Lihat [bagian 9](#9-quick-command-stok--katalog); perintah butuh qty + nama/SKU |
| Order dobel | Guard duplikat 60 detik hanya untuk SKU+qty sama di thread sama; cek manual di tab Transaksi |
| Chat pribadi tidak dibalas | Memang begitu: `com.whatsapp` diabaikan by design |
| Build gagal `JAVA_HOME not set` | Set `JAVA_HOME` ke JDK 25 (JBR Android Studio juga bisa) |

---

## 15. Struktur repo

```
.
├── app
│   ├── build.gradle.kts                  # versi app, minSdk/targetSdk, dependencies
│   └── src/main
│       ├── AndroidManifest.xml           # izin, listener service, foreground service, boot receiver
│       ├── assets/template-katalog-toko.xlsx
│       ├── java/id/replyforge/agent      # 20 kelas Java (lihat tabel arsitektur)
│       └── res                            # layout, drawable, font Lato/Noto Mono, tema cream/rose
├── gradle
│   ├── libs.versions.toml                # version catalog
│   ├── gradle-daemon-jvm.properties      # pin toolchain JVM 25
│   └── wrapper                           # Gradle 9.6.0
├── build.gradle.kts
├── settings.gradle.kts                   # rootProject "ReplyForgeAndroidAgent"
├── gradle.properties
└── .gitignore
```

Riwayat rilis dan APK ada di tab [Releases](../../releases).

---

## 16. Lisensi & kredit

Belum ada lisensi open source yang ditetapkan untuk repo ini — hak cipta sepenuhnya pada
pemilik repo. Kalau kamu ingin memakai, memodifikasi, atau mendistribusikan kode ini,
hubungi pemilik lebih dulu.

Dibangun dengan:

- AndroidX AppCompat, Material Components, RecyclerView, DynamicAnimation
- Font **Lato** (SIL Open Font License) dan **Noto Mono** (SIL Open Font License)
- Default AI endpoint: Google Generative Language API (mode OpenAI-compatible), model dapat diganti

---

<p align="center"><sub>ReplyForge v2.0.0 — dirawat oleh <a href="https://github.com/royaldinan">royaldinan</a></p>
