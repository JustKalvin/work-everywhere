# Work Everywhere

APK Android pribadi untuk menjalankan Codex CLI, Git, dan GitHub CLI langsung pada HP ARM64. APK memuat shell, terminal interaktif, dan paket CLI sehingga instalasi runtime bisa berlangsung offline. Login, model, dan GitHub menggunakan internet.

## Mulai pada POCO

1. Pasang APK bertanda tangan dan buka Work Everywhere. Tunggu hingga tombol **Sesi** aktif.
2. Pilih **Sesi → Periksa CLI**. Terminal harus menampilkan versi Bash, Git, GitHub CLI, Codex, dan ripgrep.
3. Gunakan **Login GitHub** dan **Login ChatGPT**. Untuk ChatGPT, aplikasi membuka halaman OAuth di browser HP. Selesaikan login dan kembali ke Work Everywhere. Jika browser tertutup, ketuk **Buka login** untuk melanjutkan permintaan yang sama.
4. Pilih **Buka Codex**, lalu pilih folder kerja. Saat pertama kali masuk, folder proyek masih kosong. Minta Codex mengkloning repo privat. Pada sesi berikutnya, pilih folder repo itu untuk melihat konteks branch. Menu **Sesi** juga menampilkan terminal yang sudah dibuka.
5. Ketuk prompt terminal atau tombol **Ketik** untuk membuka keyboard HP. Masukkan perintah dan ketuk **↵** untuk mengirimnya.
6. Izinkan notifikasi agar hasil tugas dapat membuka sesi asal. Riwayat terminal aktif berada di layanan aplikasi. Android yang mematikan proses akan menghentikan PTY tersebut.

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
