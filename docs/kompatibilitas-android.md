# Kompatibilitas Android

Versi 0.6.0 menyertakan paket ARM64 untuk Git, Codex, dan Claude Code. Android API 26 merupakan batas instalasi dalam manifest. Bukti per perangkat di bawah menggunakan hasil pengujian yang dicatat, termasuk jenis profil yang digunakan.

| Perangkat atau profil | Pengujian |
| --- | --- |
| POCO X5 5G, model 22111317PG, Android 13 (API 33), ARM64 | Instalasi APK pembaruan 0.6.0 melalui ADB. |
| Profil tablet 800 × 1280 dp dan 1280 × 800 dp, API 33 (Robolectric) | Pemilihan kedua agent, akses pemilih arsip transfer, tampilan terminal, dan koneksi input keyboard. |

## Mengulangi pengujian perangkat

Dengan perangkat terhubung, jalankan `python tools/make_transfer_fixtures.py`. Gunakan direktori yang dicetak sebagai nilai properti Gradle `-PtransferFixtures=<direktori>` ketika menjalankan `:app:assembleRelease :app:assembleReleaseAndroidTest`. Tanda tangani kedua APK dengan kunci yang sama. Untuk APK pengujian, script `tools/sign-apk.ps1` menerima `-UnsignedApk` dan `-OutputApk`.

Setelah memasang APK aplikasi dan APK pengujian, jalankan `adb shell am instrument -w dev.workeverywhere.acceptance/dev.workeverywhere.DeviceAcceptance`. Runner memulihkan percakapan sintetis dalam direktori cache tersendiri dan menjalankan Git serta kedua CLI. Model uji berada di loopback perangkat. Pemeriksaan login melaporkan status dari CLI perangkat. Skenario `-e scenario layout` menjalankan pemeriksaan tampilan, keyboard, dan terminal saja.
