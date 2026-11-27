# Work Everywhere

APK Android pribadi untuk mengerjakan repo di HP ARM64 melalui terminal interaktif Codex CLI atau Claude Code. Kedua agent dan Git berjalan di HP. Login, model, dan GitHub menggunakan internet.

Lihat [matriks pengujian HP dan tablet Android](docs/kompatibilitas-android.md) untuk profil dan hasil per perangkat.

## Melanjutkan sesi laptop di Android

Di laptop, jeda agent setelah giliran selesai. Dari folder Work Everywhere, pilih percakapan yang berasal dari worktree tujuan transfer. Contoh PowerShell berikut memakai Codex. Ganti `codex` dengan `claude` untuk Claude Code.

```powershell
python tools/export_session.py codex --repo C:\Projects\aplikasi --list
python tools/export_session.py codex --repo C:\Projects\aplikasi --session UUID-DARI-DAFTAR --out "$env:USERPROFILE\Downloads\aplikasi.we-session.zip"
```

Salin ZIP ke **Download** di HP atau tablet melalui USB. Di Work Everywhere, pilih agent asal → **Impor sesi laptop** → pilih ZIP. Aplikasi memulihkan percakapan dan membuka terminal di salinan privat repo di `~/projects`. Setelah transfer, laptop bisa dimatikan. Agent memakai login di perangkat Android.

Paket berisi riwayat commit branch aktif, staging, perubahan yang belum di-stage, file untracked yang tidak diabaikan Git, serta percakapan yang dipilih. ZIP dapat berisi kode privat dan isi pesan. Simpan di tempat yang kamu percaya. Untuk remote GitHub bernama `origin`, aplikasi juga memulihkan URL HTTPS bersih dan referensi upstream yang tersedia. Ekspor ulang ke nama file baru. Mengimpor paket yang sama kembali membuka pekerjaan lokal yang sudah dipulihkan. Untuk saat ini, selesaikan konflik dan gunakan worktree lengkap tanpa submodule sebelum transfer.

Ekspor mendukung repo SHA-1 dan SHA-256 serta entri `git add -N`. Ekspor akan menjelaskan kendalanya jika worktree menggunakan Git LFS/filter checkout, sparse checkout, atau file bertanda `assume-unchanged`.

## Memeriksa perubahan Git

Dari terminal agent, pilih **Sesi → Git · Changes & History**. **Changes** menampilkan diff staged dan unstaged secara terpisah, termasuk untuk satu file yang di-stage sebagian. Ketuk file untracked untuk membaca isinya sebagai diff. **History** menampilkan commit branch aktif. Ketuk commit lalu file untuk melihat perubahannya. Untuk merge, diff menggunakan parent pertama.

Label **Ada di** dan **Lokal** memakai referensi upstream di perangkat dari fetch terakhir. Setelah agent menjalankan `git fetch`, ketuk **Muat ulang** untuk melihat status terbaru. Tanpa upstream atau referensi yang bisa dibaca, layar menampilkan keterangannya.

## Mulai pada POCO

1. Pasang APK bertanda tangan dan buka Work Everywhere. Pilih **Claude Code** (oranye) atau **Codex** (hijau). Setiap bagian memiliki daftar sesinya sendiri.
2. Pilih **Sesi → Periksa CLI** untuk melihat versi agent atau status instalasinya, beserta versi Bash, Git, GitHub CLI, dan ripgrep.
3. Untuk repo privat, pilih **Sesi → Login GitHub** dan selesaikan otorisasi di browser HP.
4. Pilih **Sesi → Clone repo**, masukkan `pemilik/repo` atau URL HTTPS repo GitHub, lalu pilih folder tujuan, misalnya **Penyimpanan internal → Documents**. Ketuk **Clone repo di folder ini**. Repo akan terlihat di File Manager sebagai `Documents/nama-repo`. Saat pertama memakai penyimpanan bersama, izinkan akses file di pengaturan Android dan kembali ke aplikasi.
5. Ketuk **Buka folder kerja → Folder HP**, pilih repo, lalu ketuk **Gunakan folder ini**. **Folder aplikasi** membuka proyek privat di `~/projects`. Untuk Claude Code, pembukaan pertama mengunduh CLI dari distribusi resmi Anthropic dan memeriksa SHA-256. Sediakan ruang sekitar 360 MB untuk executable. Ikuti login akun Claude di browser, lalu kembali ke terminal. Codex memakai login ChatGPT tersendiri.
6. Ketuk terminal atau **Ketik** untuk membuka keyboard. Tulis permintaan, lalu tekan **↵**. Di Codex, ketik `/` di awal pesan untuk membuka daftar perintah seperti `/permissions` atau `/model`. Ketik `$` untuk memilih skill. Gunakan **↑**, **↓**, dan **↵** untuk memilih dari daftar.
7. Pilih **Sesi → Latar terminal** untuk mengganti warna latar semua sesi. Pilihan hijau hutan, grafit, atau biru malam juga berlaku saat aplikasi dibuka kembali.
8. Pilih **Sesi → Sesi baru di folder ini** untuk membuka terminal paralel dengan agent dan folder yang sama. Untuk melanjutkan percakapan yang tersimpan, buka agent di folder asalnya lalu gunakan `/resume`. Untuk menutup satu sesi, pilih **Hapus sesi**, pilih nomor sesi, lalu konfirmasi.
9. Izinkan notifikasi agar hasil tugas dan permintaan persetujuan dapat membuka sesi asal. Layanan aplikasi memiliki sesi aktif saat layar terkunci. Jika Android menghentikan proses aplikasi, sesi aktif berakhir. Riwayat masing-masing agent tersimpan di direktori privatnya, `~/.codex` atau `~/.claude`.
10. Untuk melihat file konfigurasi dan riwayat di HP, ketuk **Open Codex Folder** atau **Open Claude Folder** dari bagian agent. Ketuk subfolder untuk menjelajah atau file teks untuk membaca pratinjau. **Sesi → Back to menu** membuka halaman pemilihan agent. Sesi yang berjalan bisa dibuka lagi lewat **Sesi** di bagian asalnya.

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

Setelah pemasangan dan otorisasi ADB, buka kunci HP dan jalankan `python tools/device_smoke.py` untuk menguji **Codex → Sesi → Periksa CLI** atau tambahkan `--agent "Claude Code"` untuk menguji bagian Claude. Skenario login, push, dua worktree, koneksi terputus, dan Doze tercantum dalam [spesifikasi](.scratch/work-everywhere-v1/spec.md).

Terminal menggunakan [Termux terminal-view dan terminal-emulator v0.118.3](https://github.com/termux/termux-app/tree/v0.118.3) dan paket ARM64 dari [termux-packages](https://github.com/termux/termux-packages).

Claude Code memakai distribusi resmi Anthropic untuk Linux ARM64 musl. Work Everywhere menjalankannya melalui [PRoot Termux](https://github.com/termux/proot) dengan loader musl dan BusyBox dari [Alpine Linux 3.23](https://dl-cdn.alpinelinux.org/alpine/v3.23/releases/aarch64/). Login mengikuti [panduan autentikasi Claude Code](https://code.claude.com/docs/en/authentication).
