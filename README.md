# Work Everywhere

APK Android pribadi untuk mengerjakan repo di HP ARM64 melalui percakapan dengan Codex. Layar chat menampilkan balasan bertahap, Markdown, dan blok kode. Git dan alat Codex berjalan di HP. Login, model, dan GitHub menggunakan internet.

## Mulai pada POCO

1. Pasang APK bertanda tangan dan buka Work Everywhere. Tunggu hingga tombol **Sesi** aktif.
2. Pilih **Sesi → Periksa CLI**. Terminal harus menampilkan versi Bash, Git, GitHub CLI, Codex, dan ripgrep.
3. Untuk repo privat, pilih **Sesi → Login GitHub** dan selesaikan otorisasi di browser HP.
4. Pilih **Sesi → Clone repo**, masukkan `pemilik/repo` atau URL HTTPS repo GitHub, lalu pilih folder tujuan, misalnya **Penyimpanan internal → Documents**. Ketuk **Clone repo di folder ini**. Repo akan terlihat di File Manager sebagai `Documents/nama-repo`. Saat pertama memakai penyimpanan bersama, izinkan akses file di pengaturan Android dan kembali ke aplikasi.
5. Di layar utama, ketuk **Buka folder → Folder HP**, pilih repo, lalu **Gunakan folder ini**. Jika akun Codex belum masuk, selesaikan login di browser. **Folder aplikasi** membuka proyek privat di `~/projects`.
6. Ketik permintaan di **Kirim pesan ke Codex…**, lalu ketuk panah. Saat Codex bekerja, tombol kotak menghentikan respons. Ketuk **Tinjau permintaan izin** untuk membaca tindakan yang diajukan dan memilih **Izinkan sekali** atau **Tolak**. File yang Codex ubah di folder HP bisa dilihat di File Manager.
7. Ketik `/` di awal pesan untuk melihat perintah chat. Misalnya, ketik `/mo`, pilih `/model`, lalu pilih modelnya. Ketik `$` di awal kata untuk mencari skill yang tersedia di folder kerja, pilih skill, lalu lanjutkan menulis pesan. Tombol **/** dan **$** di samping kolom pesan juga membuka daftar saran.
8. Pilih **Sesi → Sesi baru di folder ini** untuk memulai chat paralel. Dari chat, **Sesi → Terminal Codex** membuka sesi CLI tersendiri di folder yang sama untuk perintah seperti `/resume`. Untuk menutup satu sesi, pilih **Hapus sesi**, pilih nomor sesi, lalu konfirmasi.
9. Izinkan notifikasi agar hasil tugas dan permintaan persetujuan dapat membuka sesi asal. Layanan aplikasi memiliki sesi aktif saat layar terkunci. Jika Android menghentikan proses aplikasi, sesi aktif berakhir. Codex menyimpan riwayatnya di penyimpanan privat.

Pemilih folder menampilkan penyimpanan lokal yang terpasang dan dapat ditulis. Android melindungi folder privat aplikasi lain. Untuk proyek yang membutuhkan symlink atau berkas executable, gunakan folder aplikasi karena penyimpanan bersama Android membatasi fitur filesystem tersebut.

Paket native menggunakan awalan direktori Termux bawaan dan ID Android `com.termux`. APK memakai kunci privat sendiri. Periksa konflik dengan instalasi Termux lain sebelum memasang.

## Build di Windows

Gunakan JDK 17 atau lebih baru yang didukung Gradle 9.8, Android SDK Platform 36, Build Tools 36.0.0, Python 3.11+, Git, dan curl. Tetapkan `JAVA_HOME` serta `ANDROID_HOME`. Perintah berikut dijalankan dari root proyek.

```powershell
python tools/prepare.py
.\gradlew.bat :app:assembleRelease lintRelease
.\tools\sign-apk.ps1 -Sdk $env:ANDROID_HOME
```

Paket ARM64 dan library PTY dikunci dengan SHA-256. Persiapan pertama mengambil dependensi Termux ke direktori build. Sumber terminal menggunakan revisi yang sama dengan library PTY. Runtime dan pemberitahuan lisensi paket disertakan dalam APK. Distribusi paket yang lebih baru memerlukan pembaruan lockfile jika mirror sudah tidak menyimpan versi terkunci.

Hasilnya ada di `.build/Work-Everywhere-arm64.apk`. Pada Windows, script menyimpan kunci penandatangan di direktori pengguna `%LOCALAPPDATA%\WorkEverywhere\signing` dan melindungi kata sandinya dengan DPAPI. Pertahankan kunci tersebut untuk pembaruan APK. ID aplikasi dan target API 28 mengikuti kebutuhan eksekusi binary dari penyimpanan privat.

## Pengujian

Setelah pemasangan dan otorisasi ADB, buka kunci HP dan jalankan `python tools/device_smoke.py` untuk menguji jalur **Sesi → Periksa CLI**. Skenario login, push, dua worktree, koneksi terputus, dan Doze tercantum dalam [spesifikasi](.scratch/work-everywhere-v1/spec.md).

Terminal menggunakan [Termux terminal-view dan terminal-emulator v0.118.3](https://github.com/termux/termux-app/tree/v0.118.3) dan paket ARM64 dari [termux-packages](https://github.com/termux/termux-packages).
