# Menampilkan QR pairing di laptop Windows

Di folder Work Everywhere, klik dua kali **Pair a phone.cmd**. Sebuah jendela menampilkan nama laptop, kode QR, dan hitung mundur lima menit. Laptop yang menjalankan skrip itulah yang membuat undangan. Untuk menampilkan kode baru, buka kembali skrip.

APK 0.8.1 masih menggunakan USB untuk memindahkan sesi. Skrip ini menyediakan sisi laptop untuk pairing. Pemindai **Pair to Laptop** di Android dan pengiriman arsip sesi melalui Wi-Fi masih dalam pengembangan.

## Menjalankan skrip

1. Hubungkan laptop dan HP ke jaringan Wi-Fi yang sama, atau gunakan hotspot HP dan hubungkan laptop ke hotspot tersebut.
2. Jika `uv` belum terpasang, jalankan `winget install --id astral-sh.uv -e` di PowerShell, lalu buka kembali skrip. Pada pemakaian pertama, `uv` menyiapkan Python dan dependensi jika diperlukan.
3. Buka **Pair a phone.cmd**. Bila Windows Firewall meminta izin, izinkan akses pada jaringan privat yang kamu gunakan.
4. Saat klien yang kompatibel memindai QR, jendela laptop menampilkan nama HP dan meminta konfirmasi. Klik **Pair phone** jika namanya sesuai. Setelah satu permintaan disetujui atau ditolak, undangan selesai dan penerima menutup koneksi masuk.

Jika laptop memakai VPN atau beberapa adaptor jaringan, gunakan `ipconfig` untuk melihat alamat IPv4 adaptor Wi-Fi, lalu tentukan alamat tersebut saat menjalankan skrip. Contoh dari folder proyek di PowerShell

```powershell
& ".\Pair a phone.cmd" --host 192.168.1.24
```

## Bagaimana HP mengenali laptop

QR membawa alamat penerima pada jaringan lokal, nama laptop, sidik jari sertifikat TLS, dan kode sekali pakai. Klien mencocokkan sertifikat koneksi dengan sidik jari di QR sebelum mengirim permintaan. Alamat IP dapat berubah, sedangkan identitas sertifikat tetap tersimpan di profil Windows.

Laptop menyimpan identitas dan daftar HP yang disetujui di `%LOCALAPPDATA%\WorkEverywhere\wifi-pairing`. Untuk setiap HP, laptop menyimpan nama, waktu pairing, dan hash kredensial perangkat. HP menyimpan kredensial aslinya agar dapat membuktikan identitasnya lagi saat fitur transfer tersedia.

### Format untuk klien Android

- QR versi 1 berisi JSON dengan `type` bernilai `work-everywhere.pair`, `version` bernilai `1`, serta `laptop`, `url`, `certSha256`, `code`, dan `expiresAt` (detik Unix). `certSha256` adalah SHA-256 atas sertifikat leaf dalam format DER, ditulis dalam heksadesimal huruf kecil.
- Hubungkan ke URL HTTPS dari QR dan verifikasi sidik jari sebelum mengirim kredensial. Kirim `POST /v1/pair` dengan `Authorization: Bearer <code>` dan body JSON berisi `phoneName` dan `deviceCredential`. Nama HP harus bisa ditampilkan dan panjangnya 1–64 karakter. Kredensial adalah 32 byte acak yang dibuat HP dan dikodekan sebagai base64url tanpa padding.
- Tunggu jawaban pengguna di laptop hingga undangan kedaluwarsa. Respons `200 {"status":"paired"}` menunjukkan bahwa laptop telah menyimpan pairing. Klien menyimpan sidik jari laptop untuk koneksi berikutnya.
