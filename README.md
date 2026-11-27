# Work Everywhere

APK Android pribadi untuk mengerjakan repo di HP ARM64 melalui terminal interaktif Codex CLI atau Claude Code. Kedua agent dan Git berjalan di HP. Login, model, dan GitHub menggunakan internet.

Lihat [matriks pengujian HP dan tablet Android](docs/kompatibilitas-android.md) untuk profil dan hasil per perangkat.

## Melanjutkan sesi laptop di Android

Untuk transfer tanpa kabel, buka **Pair a phone.cmd** di Windows dan **Pair to Laptop → Scan laptop QR** di HP satu kali. Untuk pemakaian berikutnya buka **Wi-Fi transfers.cmd** dan jalankan skill dari sesi yang ingin dipindah. Lihat [panduan transfer dua arah lewat Wi-Fi](docs/pair-to-laptop.md).

Di laptop, jeda agent setelah giliran selesai. Dari folder Work Everywhere, pilih percakapan yang berasal dari worktree tujuan transfer. Contoh PowerShell berikut memakai Codex. Ganti `codex` dengan `claude` untuk Claude Code.

```powershell
python tools/export_session.py codex --repo C:\Projects\aplikasi --list
python tools/export_session.py codex --repo C:\Projects\aplikasi --session UUID-DARI-DAFTAR --out "$env:USERPROFILE\Downloads\aplikasi.we-session.zip"
```

Salin ZIP ke **Download** di HP atau tablet melalui USB. Di Work Everywhere, pilih agent asal → **Import laptop session** → pilih ZIP. Aplikasi memulihkan percakapan dan membuka terminal di salinan privat repo di `~/projects`. Setelah transfer, laptop bisa dimatikan. Agent memakai login di perangkat Android.

Paket berisi riwayat commit branch aktif, staging, perubahan yang belum di-stage, file untracked yang tidak diabaikan Git, serta percakapan yang dipilih. ZIP dapat berisi kode privat dan isi pesan. Simpan di tempat yang kamu percaya. Untuk remote GitHub bernama `origin`, aplikasi juga memulihkan URL HTTPS bersih dan referensi upstream yang tersedia. Ekspor ulang ke nama file baru. Mengimpor paket yang sama kembali membuka pekerjaan lokal yang sudah dipulihkan. Untuk saat ini, selesaikan konflik dan gunakan worktree lengkap tanpa submodule sebelum transfer.

Ekspor mendukung repo SHA-1 dan SHA-256 serta entri `git add -N`. Ekspor akan menjelaskan kendalanya jika worktree menggunakan Git LFS/filter checkout, sparse checkout, atau file bertanda `assume-unchanged`.

## Mengembalikan sesi HP ke laptop

Buka percakapan yang ingin dipindah di Work Everywhere. Di **Codex** ketik `$move-session-to-laptop`. Di **Claude Code** ketik `/move-session-to-laptop`. Untuk Wi-Fi, buka penerima Windows di atas. Untuk transfer USB, sambungkan kabel data, buka kunci HP, dan pilih **File Transfer**.

Di Windows, biarkan **Receive phone sessions.cmd** terbuka. Penerima memasangkan satu HP dengan satu worktree laptop. Jika dibuka dari checkout Work Everywhere, tujuan defaultnya adalah checkout itu. Untuk repo lain, jalankan `& ".\Receive phone sessions.cmd" --repo "C:\Projects\aplikasi"` dari PowerShell di folder Work Everywhere. Windows memerlukan Python 3.11+ dan Git. Tutup jendela untuk menghentikan penerima.

Rencana pemulihan, daftar bentrok, konfirmasi penghapusan, dan hasil akhir muncul di percakapan HP. Jika repo laptop masih sama seperti saat berangkat, hasil kembali ke folder asal. Jika kedua sisi berubah, pengguna dapat memeriksa hasil di worktree baru. ZIP dan laporan disimpan di `Internal storage/agent_sessions`. Saat waktunya melanjutkan, gunakan folder dan perintah resume yang diberikan di laporan akhir.

## Cleaner

Dari halaman awal, ketuk **Cleaner**. **Workspaces** menampilkan sesi Codex dan Claude Code per folder, serta repo yang di-clone lewat aplikasi. **Laptop imports** mengelompokkan ZIP sumber, repo hasil impor, dan sesi yang memakai repo itu. Centang file ZIP untuk membuang arsipnya, centang percakapan untuk menghapus riwayatnya, atau centang folder untuk menghapus seluruh repo lokal dan sesi terkait. Mencentang seluruh percakapan secara terpisah mempertahankan folder. Untuk folder yang hanya dibuka sebagai workspace, hanya sesi yang bisa dipilih.

Ketuk **Review deletion** untuk melihat target, perkiraan ukuran, terminal yang akan ditutup, dan peringatan Git berdasarkan referensi terakhir di HP. **Delete permanently** menjalankan penghapusan. Jika identitas percakapan di terminal aktif tidak dapat dipastikan, Cleaner meminta terminal terkait dipilih secara eksplisit atau ditutup dahulu.

Impor lama dikenali dari penanda repo dan sidik jari ZIP di `agent_sessions` atau `Download`. Untuk ZIP di lokasi lain, gunakan **More → Link an earlier import ZIP**. Versi sebelum 0.7.0 belum mencatat lokasi seluruh clone. Pilih **Manage this clone** pada kandidat yang ditemukan, atau **More → Locate an earlier clone** untuk memilih repo lama secara langsung. Sumber cloud hanya ditampilkan sebagai referensi.

## Memeriksa perubahan Git

Dari terminal agent, pilih **Menu → Git · Changes & History**. **Changes** menampilkan diff staged dan unstaged secara terpisah, termasuk untuk satu file yang di-stage sebagian. Ketuk file untracked untuk membaca isinya sebagai diff. **History** menampilkan commit branch aktif. Ketuk commit lalu file untuk melihat perubahannya. Untuk merge, diff menggunakan parent pertama.

Label **On** dan **Local** memakai referensi upstream di perangkat dari fetch terakhir. Setelah agent menjalankan `git fetch`, ketuk **Refresh** untuk melihat status terbaru. Tanpa upstream atau referensi yang bisa dibaca, layar menampilkan keterangannya.

## Mulai pada POCO

1. Pasang APK bertanda tangan dan buka Work Everywhere. Pilih **Claude Code** (oranye) atau **Codex** (hijau). Setiap bagian memiliki daftar sesinya sendiri.
2. Untuk masuk ke GitHub, ketuk **GitHub** di halaman awal dan selesaikan otorisasi di browser HP. Login ini digunakan oleh kedua agent.
3. Dari halaman agent, pilih **Clone repository**, masukkan `pemilik/repo` atau URL HTTPS repo GitHub, lalu pilih folder tujuan, misalnya **Internal storage → Documents**. Ketuk **Clone repository here**. Repo akan terlihat di File Manager sebagai `Documents/nama-repo`. Saat pertama memakai penyimpanan bersama, izinkan akses file di pengaturan Android dan kembali ke aplikasi.
4. Ketuk **Open workspace → Device folder**, pilih repo, lalu ketuk **Use this folder**. **App folder (~/projects)** membuka proyek privat di `~/projects`. Untuk Claude Code, pembukaan pertama mengunduh CLI dari distribusi resmi Anthropic dan memeriksa SHA-256. Sediakan ruang sekitar 360 MB untuk executable. Ikuti login akun Claude di browser, lalu kembali ke terminal. Codex memakai login ChatGPT tersendiri.
5. Ketuk terminal atau **Keyboard** untuk membuka keyboard. Tulis permintaan, lalu tekan **↵**. Untuk mendikte di Codex atau Claude Code, ketuk **Voice**, gunakan mikrofon keyboard, lalu ketuk **Insert**. Periksa prompt dan tekan **↵** untuk mengirim. Di Codex, ketik `/` di awal pesan untuk membuka daftar perintah seperti `/permissions` atau `/model`. Ketik `$` untuk memilih skill. Gunakan **↑**, **↓**, dan **↵** untuk memilih dari daftar.
6. Pilih **Menu → Terminal background** untuk mengganti warna latar semua sesi. Pilihan hijau hutan, grafit, atau biru malam juga berlaku saat aplikasi dibuka kembali.
7. Di halaman awal, **Continue working** membuka sesi terakhir yang kamu gunakan. Jika terminal sudah berhenti, aplikasi membuka kembali percakapan yang tersimpan di workspace asalnya. Untuk memilih terminal lain, gunakan **Menu → Sessions**. Di sana kamu juga bisa memilih **Rename Session**. Untuk menutup terminal, pilih **Menu → Delete session** lalu konfirmasi.
8. **Needs attention** muncul saat agent meminta persetujuan atau jawaban. Ketuk untuk membuka sesi yang menunggu. Jika beberapa sesi menunggu, pilih salah satu dari daftar. Kamu juga bisa mengetuk notifikasi Android untuk membuka sesi asal. Agent dapat berjalan saat layar terkunci. Jika Android menghentikan proses aplikasi, riwayat tersimpan di `~/.codex` atau `~/.claude`.
9. Untuk melihat file konfigurasi dan riwayat di HP, ketuk **Open Codex Folder** atau **Open Claude Folder** dari bagian agent. Ketuk subfolder untuk menjelajah atau file teks untuk membaca pratinjau. **Menu → Main menu** membuka halaman awal.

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

Setelah pemasangan dan otorisasi ADB, buka kunci HP dan jalankan `python tools/device_smoke.py` untuk menguji **Codex → Menu → Sessions** atau tambahkan `--agent "Claude Code"` untuk menguji bagian Claude. Skenario login, push, dua worktree, koneksi terputus, dan Doze tercantum dalam [spesifikasi](.scratch/work-everywhere-v1/spec.md).

Terminal menggunakan [Termux terminal-view dan terminal-emulator v0.118.3](https://github.com/termux/termux-app/tree/v0.118.3) dan paket ARM64 dari [termux-packages](https://github.com/termux/termux-packages).

Claude Code memakai distribusi resmi Anthropic untuk Linux ARM64 musl. Work Everywhere menjalankannya melalui [PRoot Termux](https://github.com/termux/proot) dengan loader musl dan BusyBox dari [Alpine Linux 3.23](https://dl-cdn.alpinelinux.org/alpine/v3.23/releases/aarch64/). Login mengikuti [panduan autentikasi Claude Code](https://code.claude.com/docs/en/authentication).
