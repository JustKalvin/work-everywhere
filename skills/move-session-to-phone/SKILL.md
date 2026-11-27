---
name: move-session-to-phone
description: Pindahkan sesi Codex atau Claude Code dari laptop Windows ke HP Android untuk dilanjutkan di Work Everywhere, termasuk mengirim ZIP sesi yang sudah ada melalui kabel USB dalam mode File Transfer.
---

# Move session to phone

Jalankan transfer untuk pengguna. Tujuannya adalah `Penyimpanan internal/agent_sessions/<nama>.we-session.zip` di HP yang dipilih.

1. Dari direktori skill ini, jalankan `powershell.exe -NoProfile -File .\scripts\phone-transfer.ps1`. Tanpa argumen, helper hanya memeriksa perangkat. Jika HP belum siap, minta pengguna **sambungkan kabel data, buka kunci HP, pilih File Transfer / Transfer file pada notifikasi USB, lalu kabari setelah siap**. Tunggu jawaban dan periksa ulang. ADB, Wi-Fi, USB debugging, dan mode transfer foto tidak membuktikan kesiapan File Transfer. Jika muncul beberapa HP atau penyimpanan, gunakan pilihan eksplisit pengguna dengan `-DeviceId` atau `-StorageName`. Pertahankan ID perangkat dari hasil pemeriksaan saat mengirim.
2. Jika pengguna memberikan ZIP sesi yang sudah ada, langsung gunakan file itu. Jika meminta sesi aktif, gunakan agent, worktree, dan ID percakapan dari konteks saat ini (untuk Codex, periksa juga `CODEX_THREAD_ID`). Cocokkan ID dengan daftar exporter. Jika pilihan sesi belum jelas, tampilkan tanggal dan ID yang cocok lalu minta pengguna memilih. Jangan menebak dari sesi terbaru.
3. Untuk membuat ZIP, gunakan exporter Work Everywhere. Contoh PowerShell berikut dijalankan dari direktori skill. Isi `$agent` dengan `codex` atau `claude`, `$repo` dengan path worktree sesi, dan `$sessionId` dengan ID yang dipilih. Resolusi path mengikuti junction instalasi ke checkout Work Everywhere.

   ```powershell
   $exporter = python -c "from pathlib import Path; print(Path('SKILL.md').resolve().parents[2] / 'tools' / 'export_session.py')"
   python "$exporter" $agent --repo "$repo" --list
   # Setelah memilih ID, simpan arsip di luar worktree.
   $zip = Join-Path $env:TEMP "$agent-$sessionId-$([guid]::NewGuid().ToString('N').Substring(0,8)).we-session.zip"
   python "$exporter" $agent --repo "$repo" --session $sessionId --out "$zip"
   if ($LASTEXITCODE -ne 0) { throw 'Ekspor gagal. Periksa pesan exporter.' }
   ```

4. Jalankan helper dengan path ZIP dan ID perangkat dari langkah pertama. Helper membuat atau memakai kembali folder `agent_sessions`, menyalin ZIP, lalu membaca kembali file di HP dan membandingkan SHA-256. Tunggu sampai keluar `VERIFIED`. Saat kabel terputus, minta pengguna menyambung kembali dalam mode File Transfer. Ulangi dengan ZIP, nama file, dan HP yang sama. Jika isi file bernama sama berbeda, laporkan benturan dan pertahankan kedua file sampai pengguna menentukan nama tujuan baru.

   ```powershell
   powershell.exe -NoProfile -File .\scripts\phone-transfer.ps1 -DeviceId "$deviceId" -Archive "$zip"
   ```

5. Beri tahu nama HP dan path ZIP yang terverifikasi. Untuk menyelesaikan operasi pindah, ikuti aturan konfirmasi penghapusan yang berlaku. Jika konfirmasi diperlukan, sebutkan path lengkap ZIP laptop yang akan dihapus, lalu tunggu persetujuan pengguna. Hapus hanya ZIP lokal itu setelah verifikasi dan persetujuan, selama SHA-256 lokal masih cocok. Jika ZIP lokal dipertahankan, beri tahu pengguna bahwa salinannya masih ada. Akhiri dengan petunjuk **Work Everywhere → pilih agent asal → Impor sesi laptop → Penyimpanan internal → agent_sessions → pilih ZIP**.
