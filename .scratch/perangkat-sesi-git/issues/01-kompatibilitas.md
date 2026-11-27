# 01 · Kompatibilitas HP dan tablet Android

Status: ready-for-agent

APK 0.5.0 memakai Android API 26 sebagai batas minimum instalasi. Library terminal, paket Git dan Codex, serta distribusi Claude Code yang dikemas saat ini khusus ARM64. POCO X5 5G merupakan perangkat fisik yang sudah dipakai untuk instalasi. Angka minimum instalasi belum membuktikan kedua CLI berjalan di setiap versi Android.

Mulai pengujian dari APK ARM64 yang sudah tersedia. Uji di HP dan tablet Android, termasuk penggunaan terminal dan keyboard dalam orientasi potret dan lanskap. Untuk setiap kombinasi yang dinyatakan didukung, verifikasi instalasi, login ke kedua agent, penggunaan Git, dan kelanjutan pekerjaan saat layar terkunci. Catat model perangkat atau profil emulator, arsitektur CPU, versi Android, dan hasil setiap skenario.

## Comments

27 November 2026 — HP dan tablet Android merupakan usulan prioritas. Cakupan iPhone dan iPad masih terbuka. Menjalankan CLI langsung di perangkat Apple memerlukan runtime yang sesuai dengan aturan penandatanganan kode serta strategi untuk tugas saat layar terkunci. [Penandatanganan kode di iOS dan iPadOS](https://support.apple.com/guide/security/app-code-signing-process-sec7c917bf14/web) · [Eksekusi di latar belakang](https://developer.apple.com/documentation/backgroundtasks/choosing-background-strategies-for-your-app)

27 November 2026 — Pengguna menetapkan HP dan tablet Android sebagai cakupan tahap ini. Dukungan iPhone dan iPad ditunda.
