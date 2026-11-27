# Menampilkan QR pairing di laptop Windows

Di folder Work Everywhere, klik dua kali **Pair a phone.cmd**. Sebuah jendela menampilkan nama laptop, kode QR, dan hitung mundur lima menit. Laptop yang menjalankan skrip itulah yang membuat undangan. Untuk menampilkan kode baru, buka kembali skrip.

Mulai APK 0.9.0, Work Everywhere dapat menerima sesi laptop dan mengembalikan sesi HP lewat Wi-Fi. Pasangkan HP satu kali. Selama transfer, jalankan penerima di laptop dan buka Work Everywhere di HP.

## Menjalankan skrip

1. Hubungkan laptop dan HP ke jaringan Wi-Fi yang sama, atau gunakan hotspot HP dan hubungkan laptop ke hotspot tersebut.
2. Jika `uv` belum terpasang, jalankan `winget install --id astral-sh.uv -e` di PowerShell, lalu buka kembali skrip. Pada pemakaian pertama, `uv` menyiapkan Python dan dependensi jika diperlukan.
3. Buka **Pair a phone.cmd**. Bila Windows Firewall meminta izin, izinkan akses pada jaringan privat yang kamu gunakan.
4. Di menu utama HP, ketuk **Pair to Laptop → Scan laptop QR**, izinkan kamera, arahkan ke QR, lalu ketuk **Continue**. Periksa nama HP di laptop dan klik **Pair phone**. Jika diminta di HP, ketuk **Allow device storage for incoming sessions**.
5. Biarkan jendela terbuka. Untuk transfer berikutnya, buka **Wi-Fi transfers.cmd** jika penerima sudah ditutup. Laptop menerima koneksi HTTPS di port TCP 47932. Hanya satu jendela penerima yang perlu dibuka. Jika alamat Wi-Fi laptop berubah, masukkan alamat yang ditampilkan jendela ke **Pair to Laptop → Update laptop IP**. Pasangan dan sertifikat tetap tersimpan.

## Memindahkan sesi

Jika kamu mengirim versi terbaru dari sesi yang sudah ada di HP, impor ZIP baru seperti biasa. Aplikasi membuat salinan percakapan dan folder kerja tersendiri untuk versi itu. Perubahan pada sesi lama di HP tetap tersimpan. Memilih ZIP yang sama lagi membuka salinan yang sudah ada.

- **Laptop ke HP.** Dari sesi Codex di laptop, jalankan `$move-session-to-phone` (Claude Code memakai `/move-session-to-phone`). Skill menyiapkan ZIP dan menunggu konfirmasi SHA-256 dari HP. Di aplikasi, pilih agent asal → **Import laptop session** lalu pilih ZIP dari **Internal storage → agent_sessions**.
- **HP ke laptop.** Dari sesi Codex di HP, jalankan `$move-session-to-laptop` (Claude Code memakai `/move-session-to-laptop`). Untuk repo yang sebelumnya dikirim dari laptop, penerima mengenali worktree asal dari arsip keberangkatan. Untuk sesi yang bermula di HP, klik **Select return worktree** di laptop. Baca daftar konflik dan rencana di sesi HP, lalu setujui rencana untuk memulihkan. Laporan terakhir menampilkan folder dan perintah untuk melanjutkan sesi.
- **Jika koneksi terputus.** Buka kembali penerima dan Work Everywhere pada jaringan yang sama. Pengiriman yang sedang menunggu dicoba ulang. Skill dapat menunggu ID transfer yang sama. Bila ada nama file yang sama dengan isi berbeda, lihat pesannya di **Pair to Laptop** dan gunakan nama ZIP baru.

Jika laptop memakai VPN atau beberapa adaptor jaringan, gunakan `ipconfig` untuk melihat alamat IPv4 adaptor Wi-Fi, lalu tentukan alamat tersebut saat menjalankan skrip. Contoh dari folder proyek di PowerShell

```powershell
& ".\Pair a phone.cmd" --host 192.168.1.24
```

## Bagaimana HP mengenali laptop

QR membawa alamat penerima pada jaringan lokal, nama laptop, sidik jari sertifikat TLS, dan kode sekali pakai. Klien mencocokkan sertifikat koneksi dengan sidik jari di QR sebelum mengirim permintaan. Alamat IP dapat berubah, sedangkan identitas sertifikat tetap tersimpan di profil Windows.

Laptop menyimpan identitas, daftar HP yang disetujui, dan arsip antrean di `%LOCALAPPDATA%\WorkEverywhere\wifi-pairing`. Untuk setiap HP, laptop menyimpan nama, waktu pairing, dan hash kredensial perangkat. HP menyimpan kredensial di penyimpanan privat aplikasi. ZIP keluar dan laporan pulang HP berada di `~/.work-everywhere/wifi/<sidik-jari-laptop>/`. Transfer mendukung file hingga 2 GiB selama ruang penyimpanan mencukupi.

### Format untuk klien Android

- QR versi 1 berisi JSON dengan `type` bernilai `work-everywhere.pair`, `version` bernilai `1`, serta `laptop`, `url`, `certSha256`, `code`, dan `expiresAt` (detik Unix). `certSha256` adalah SHA-256 atas sertifikat leaf dalam format DER, ditulis dalam heksadesimal huruf kecil.
- Hubungkan ke URL HTTPS dari QR dan verifikasi sidik jari sebelum mengirim kredensial. Kirim `POST /v1/pair` dengan `Authorization: Bearer <code>` dan body JSON berisi `phoneName` dan `deviceCredential`. Nama HP harus bisa ditampilkan dan panjangnya 1–64 karakter. Kredensial adalah 32 byte acak yang dibuat HP dan dikodekan sebagai base64url tanpa padding.
- Tunggu jawaban pengguna di laptop hingga undangan kedaluwarsa. Respons `200 {"status":"paired"}` menunjukkan bahwa laptop telah menyimpan pairing. Klien menyimpan sidik jari laptop untuk koneksi berikutnya.
