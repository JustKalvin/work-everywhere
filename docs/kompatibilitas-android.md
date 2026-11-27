# Kompatibilitas Android

Versi 0.6.0 menyertakan paket ARM64 untuk Git, Codex, dan Claude Code. Android API 26 merupakan batas instalasi dalam manifest. Bukti per perangkat di bawah menggunakan hasil pengujian yang dicatat, termasuk jenis profil yang digunakan.

| Perangkat atau profil | Pengujian |
| --- | --- |
| POCO X5 5G, model 22111317PG, Android 13 (API 33), ARM64 | Pembaruan APK, terminal native untuk kedua agent, input keyboard dalam potret dan lanskap, Git, dan pemulihan sesi. Kedua CLI mengirim konteks laptop yang benar ke model uji yang berjalan di HP saat layar terkunci. |
| Layar tablet virtual 800 × 1280 dp dan 1280 × 800 dp pada POCO yang sama | Activity Android berjalan di display virtual terpisah. Pada kedua ukuran, terminal Codex dan Claude Code terbuka, terhubung ke keyboard, dan pemeriksaan CLI selesai. CPU serta sistem operasi mengikuti POCO. |
| Profil tablet 800 × 1280 dp dan 1280 × 800 dp, API 33 (Robolectric) | Pemilihan kedua agent, akses pemilih arsip transfer, tampilan terminal, dan koneksi input keyboard. |

Status login di POCO mengonfirmasi akun Codex. Login akun Claude masih perlu diverifikasi oleh pemilik akun. Pengujian percakapan memakai model uji lokal yang memeriksa apakah permintaan lanjutan memuat pesan spesifik dari laptop. Uji layar terkunci dilakukan saat USB terhubung. Tablet fisik dan Doze berkepanjangan memerlukan pengujian tersendiri.

## Mengulangi pengujian perangkat

Dengan perangkat terhubung, jalankan `python tools/make_transfer_fixtures.py`. Gunakan direktori yang dicetak sebagai nilai properti Gradle `-PtransferFixtures=<direktori>` ketika menjalankan `:app:assembleRelease :app:assembleReleaseAndroidTest`. Tanda tangani kedua APK dengan kunci yang sama. Untuk APK pengujian, script `tools/sign-apk.ps1` menerima `-UnsignedApk` dan `-OutputApk`.

Setelah memasang APK aplikasi dan APK pengujian, jalankan `adb shell am instrument -w dev.workeverywhere.acceptance/dev.workeverywhere.DeviceAcceptance`. Runner memulihkan percakapan sintetis dalam direktori cache tersendiri dan menjalankan Git serta kedua CLI. Model uji berada di loopback perangkat. Pemeriksaan login melaporkan status dari CLI perangkat. Skenario `-e scenario layout` menjalankan pemeriksaan tampilan, keyboard, dan terminal saja.

Skenario `-e scenario tablet` membuat dua layar virtual selama pengujian. Skenario `-e scenario locked` mengunci perangkat dan memeriksa kondisi layar sebelum dan sesudah setiap giliran CLI. Hasil sukses ditandai `INSTRUMENTATION_CODE: -1`.
