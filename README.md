# Work Everywhere

APK Android pribadi untuk mengerjakan repo di HP ARM64 melalui terminal interaktif Codex CLI atau Claude Code. Kedua agent dan Git berjalan di HP. Login, model, dan GitHub menggunakan internet.

## Mulai pada POCO

1. Pasang APK bertanda tangan dan buka Work Everywhere. Tunggu hingga tombol **Sesi** aktif.
2. Pilih **Sesi → Periksa CLI** untuk melihat versi Bash, Git, GitHub CLI, Codex, dan ripgrep, serta status instalasi Claude Code.
3. Untuk repo privat, pilih **Sesi → Login GitHub** dan selesaikan otorisasi di browser HP.
4. Pilih **Sesi → Clone repo**, masukkan `pemilik/repo` atau URL HTTPS repo GitHub, lalu pilih folder tujuan, misalnya **Penyimpanan internal → Documents**. Ketuk **Clone repo di folder ini**. Repo akan terlihat di File Manager sebagai `Documents/nama-repo`. Saat pertama memakai penyimpanan bersama, izinkan akses file di pengaturan Android dan kembali ke aplikasi.
5. Dari **Sesi**, pilih **Buka Codex** atau **Buka Claude Code**, lalu **Folder HP**, pilih repo, dan ketuk **Gunakan folder ini**. **Folder aplikasi** membuka proyek privat di `~/projects`. Untuk Claude Code, pembukaan pertama mengunduh CLI dari distribusi resmi Anthropic dan memeriksa SHA-256. Sediakan ruang sekitar 360 MB untuk executable. Ikuti login akun Claude di browser, lalu kembali ke terminal. Codex memakai login ChatGPT tersendiri.
6. Ketuk terminal atau **Ketik** untuk membuka keyboard. Tulis permintaan, lalu tekan **↵**. Ketik `/` di awal pesan untuk membuka daftar perintah bawaan Codex, misalnya `/permissions` atau `/model`. Ketik `$` untuk memilih skill yang tersedia di folder kerja. Tombol **/**, **$**, **↑**, **↓**, dan **↵** di bawah terminal dapat dipakai untuk memilih dari daftar.
7. Pilih **Sesi → Latar terminal** untuk mengganti warna latar semua sesi. Pilihan hijau hutan, grafit, atau biru malam juga berlaku saat aplikasi dibuka kembali.
8. Pilih **Sesi → Sesi baru di folder ini** untuk membuka terminal paralel dengan agent dan folder yang sama. Untuk melanjutkan percakapan yang tersimpan, buka agent di folder asalnya lalu gunakan `/resume`. Untuk menutup satu sesi, pilih **Hapus sesi**, pilih nomor sesi, lalu konfirmasi.
9. Izinkan notifikasi agar hasil tugas dan permintaan persetujuan dapat membuka sesi asal. Layanan aplikasi memiliki sesi aktif saat layar terkunci. Jika Android menghentikan proses aplikasi, sesi aktif berakhir. Riwayat masing-masing agent tersimpan di direktori privatnya, `~/.codex` atau `~/.claude`.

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

Claude Code memakai distribusi resmi Anthropic untuk Linux ARM64 musl. Work Everywhere menjalankannya melalui [PRoot Termux](https://github.com/termux/proot) dengan loader musl dan BusyBox dari [Alpine Linux 3.23](https://dl-cdn.alpinelinux.org/alpine/v3.23/releases/aarch64/). Login mengikuti [panduan autentikasi Claude Code](https://code.claude.com/docs/en/authentication).
