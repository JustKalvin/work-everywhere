---
name: move-session-to-laptop
description: Dari percakapan Codex atau Claude Code di HP, kirim sesi dan repo ke laptop yang dipasangkan lewat Wi-Fi atau USB, lalu sampaikan rencana, konflik dan hasil di HP.
---

# Move session to laptop

Titik mulai transfer adalah **percakapan yang ingin dipindah di HP**. Di Codex pengguna mengetik `$move-session-to-laptop`; di Claude Code pengguna mengetik `/move-session-to-laptop`. Kerjakan ekspor dan laporkan hasil di percakapan tersebut. Windows menjalankan penerima Wi-Fi atau USB sesuai pilihan pengguna.

## Wi-Fi dari HP (default)

Jalankan dari worktree percakapan di Work Everywhere. Windows menjalankan **Wi-Fi transfers.cmd** atau **Pair a phone.cmd**. HP dan laptop harus berada di LAN yang sama. Jika belum pernah pairing, gunakan **Pair to Laptop** di menu utama HP. Folder Wi-Fi terpisah untuk setiap identitas laptop.

1. Temukan helper dan ID sesi seperti langkah 2–3 di bawah. Dari sesi aktif jalankan perintah berikut, mengganti nama agent bila memakai Claude Code:

   ```bash
   script="$PREFIX/share/work-everywhere/skills/move-session-to-laptop/scripts/export-phone.sh"
   bash "$script" --current codex --wifi
   ```

2. Simpan transfer ID dari READY. Aplikasi mengunggah ZIP dan mengambil laporan secara otomatis selama layanan Work Everywhere berjalan. Untuk sesi yang bermula di HP atau tanpa baseline yang dikenali, minta pengguna memilih **Select return worktree** di jendela penerima Windows. Jika penerima belum siap, lanjutkan permintaan yang sama.
3. Jalankan perintah berikut dengan agent dan ID yang sama. Ikuti aturan peninjauan, konflik, dan konfirmasi penghapusan pada langkah 5–6 di bawah. Jalankan approve hanya setelah rencana ditinjau dan izin yang diperlukan diperoleh.

   ```bash
   bash "$script" --current "$agent" --wifi --wait "$transferId"
   # Bila receipt konflik tiba sebelum rencana
   bash "$script" --current "$agent" --wifi --wait "$transferId" --plan
   bash "$script" --current "$agent" --wifi --approve "$transferId" "$plan"
   bash "$script" --current "$agent" --wifi --wait "$transferId" --final
   ```

4. Laporkan folder, branch dan perintah resume dari receipt akhir. Jika jaringan terputus, periksa **Pair to Laptop**, buka penerima dan lanjutkan menunggu ID yang sama. Pertahankan arsip dan data sumber sampai pengguna memutuskan pembersihannya.

## USB dari HP (jika pengguna memilih kabel)

1. Periksa `/system/bin/getprop sys.usb.state` di HP jika tersedia. Nilai yang memuat `mtp` menunjukkan mode **File Transfer**. Jika mode lain aktif atau HP belum terhubung, minta pengguna menyambungkan kabel data, membuka kunci, memilih **File Transfer**, lalu mengabari saat siap. Tunggu sebelum mengekspor. Jika Android menyembunyikan status USB, minta konfirmasi dari pengguna. Penerima Windows juga memeriksa akses MTP.
2. Gunakan agent dan worktree percakapan **saat ini**. Tunggu perubahan file selesai. Ambil `script` dari `scripts/export-phone.sh` relatif terhadap SKILL.md ini. Di Work Everywhere helper bawaan juga tersedia di `$PREFIX/share/work-everywhere/skills/move-session-to-laptop/scripts/export-phone.sh`.
3. Dari worktree sesi, jalankan `bash "$script" --current codex` atau `bash "$script" --current claude`. Helper memakai `CODEX_THREAD_ID` atau `CLAUDE_CODE_SESSION_ID`. Jika variabel tidak tersedia, cocokkan ID sesi dan lokasi transkrip dengan repo aktif; minta pilihan bila ambigu. Jalur eksplisit tersedia dengan `bash "$script" "$agent" "$sessionId"`. Jika sudah ada transfer tertunda dari permintaan ini, gunakan ID transfer itu untuk melanjutkan menunggu. Simpan ZIP keberangkatan, ZIP pulang, dan repo sumber. Jika akses penyimpanan ditolak, buka **Open workspace → Device folder** di Work Everywhere dan izinkan akses penyimpanan.
4. Catat ID dari `READY` dan beri tahu pengguna bahwa ZIP siap di `Internal storage/agent_sessions`. Penerima Windows yang sedang berjalan akan menemukannya. Jika belum dibuka, arahkan pengguna ke launcher **Receive phone sessions.cmd** di laptop. Ikuti hasil dari HP dengan `bash "$script" --current "$agent" /storage/emulated/0/agent_sessions --wait "$transferId"` (gunakan argumen eksplisit jika ID sesi diperoleh manual). Jika waktu tunggu habis, statusnya masih menunggu laptop. Lanjutkan dengan transfer ID yang sama.
5. **Periksa rencana di percakapan HP.** Jika laporan pertama berisi konflik tanpa baris `PLAN`, tampilkan path dan tunggu lagi dengan `--wait "$transferId" --plan`. Cocokkan worktree laptop dan branch pada laporan dengan tujuan pengguna. Untuk `original` atau `combined` yang sesuai, lanjutkan sesuai permintaan transfer. Untuk `conflict`, sebutkan file yang bentrok dan lokasi worktree baru sebelum memulihkan versi HP terpisah. Untuk `isolated` atau tujuan yang belum pasti, minta pengguna mengonfirmasi repo dan pemulihan terpisah. **Jika ada path yang akan dihapus dari folder asal, sebutkan seluruh path dan tunggu konfirmasi pengguna di HP.** Jangan menyetujui rencana bila pekerjaan di laptop masih sedang diedit.
6. Setelah rencana disetujui, gunakan nilai persis pada baris `PLAN`: `bash "$script" --current "$agent" /storage/emulated/0/agent_sessions --approve "$transferId" "$plan"`. Tunggu laporan akhir dengan `--wait "$transferId" --final`. Sampaikan folder, branch, dan perintah resume dari laporan. Untuk `blocked`, sampaikan alasannya. Saat kabel terputus, gunakan ID yang sama untuk melanjutkan. ZIP, laporan, dan direktori staging privat tetap tersedia. Ikuti aturan konfirmasi bila pengguna meminta pembersihan.

## Penerima di laptop Windows

Buka **Receive phone sessions.cmd** di root checkout Work Everywhere sekali dan biarkan jendelanya terbuka selama ingin menerima. Pilih worktree laptop tujuan jika diminta. Penerima membaca permintaan yang sudah selesai diekspor dari HP yang dipasangkan, menampilkan rencana pemulihan, dan mengirim hasil kembali ke HP. Saat perangkat terputus, sambungkan lagi dalam mode File Transfer. Pengguna menjalankan perintah skill hanya di sesi HP.

### Pemulihan manual untuk arsip lama dan diagnostik

Gunakan salinan skill di checkout Work Everywhere atau junction instalasinya. Dari direktori skill, cari kedua helper memakai path fisiknya:

```powershell
$here = python -B -c "from pathlib import Path; print(Path('SKILL.md').resolve().parent)"
$mtp = Join-Path (Split-Path $here -Parent) 'move-session-to-phone/scripts/phone-transfer.ps1'
$restore = Join-Path $here 'scripts/return_session.py'
powershell.exe -NoProfile -File $mtp
```

1. Jika probe belum menampilkan `READY`, minta pengguna menyambungkan kabel, membuka kunci, memilih **File Transfer**, lalu mengabari kembali. Ulangi probe. Ikat semua perintah MTP ke `-DeviceId $deviceId` hasil probe dan `-StorageName` jika diperlukan. Jika kit HP belum ada, jalankan `-ReturnAction PreparePhone`. Sampaikan path persisnya di HP. Agent HP bisa membaca `SKILL.md` di sana secara langsung. Untuk memasang sebagai slash skill, agent HP dapat menyalin folder kit itu ke direktori baru `~/.codex/skills/move-session-to-laptop` atau `~/.claude/skills/move-session-to-laptop` sesuai agent. Periksa salinan yang sudah ada sebelum memperbaruinya.
2. Jalankan `-ReturnAction List`. Pilih `<transferId>.we-return.zip` yang cocok dengan permintaan. Bila ZIP belum tersedia, minta ekspor dari sesi HP dan tunggu. Pilih direktori penerimaan privat di luar repo, misalnya `$env:LOCALAPPDATA/WorkEverywhere/returns`. Buat jika perlu. Jalankan:

```powershell
powershell.exe -NoProfile -File $mtp -DeviceId $deviceId -ReturnAction Receive -Name $name -LocalDirectory $inbox
$zip = Join-Path $inbox $name
python -B $restore $zip --info
```

3. Pilih worktree laptop asal. Coba rencana tanpa `--departure` bila skill pengiriman sudah mencatat snapshot keberangkatan. Untuk transfer lama, cocokkan `base` dengan **SHA-256 ZIP keberangkatan**. Cari salinan di laptop atau ambil ZIP keberangkatan dari HP dengan `Receive` dan bandingkan hash. Kondisi awal mencakup staging, perubahan lokal, dan file baru. Jeda penulis repo dan kedua percakapan saat menerapkan pemulihan.
4. Buat rencana dengan perintah berikut. Pada sesi asli HP atau jika kedua sumber baseline hilang, jelaskan bahwa perbandingan tiga arah belum bisa dilakukan. Setelah pengguna memilih repo laptop yang sesuai, pakai `--isolated` untuk menyimpan versi HP di worktree baru.

```powershell
$options = @($zip, '--repo', $repo, '--inbox', $inbox)
if ($departure) { $options += @('--departure', $departure) }
python -B $restore @options
```

   - `original`: kondisi laptop (branch, commit, index dan file) persis seperti saat berangkat. Gunakan versi HP di folder serta branch asal.
   - `combined`: laptop ikut berubah. Hasil gabungan masuk worktree baru. Pertahankan perubahan unik kedua sisi, termasuk staged, unstaged, dan untracked. Commit gabungan dapat dibuat di branch baru bila kedua riwayat commit bercabang.
   - `conflict`: periksa daftar path, **kirim receipt konflik ke HP segera** lewat langkah 6, lalu pulihkan versi HP di worktree terpisah agar bisa dibandingkan. Pengguna yang memilih resolusi file. Perubahan identik di kedua sisi cukup diambil sekali.
   - `isolated`: hanya snapshot HP dipulihkan di worktree baru. Beri tahu pengguna bahwa konflik belum dapat dinilai.

5. Sebelum menerapkan, ikuti instruksi repo tentang penghapusan. Jika `removed_from_original` berisi path, sebutkan path persisnya dan dapatkan konfirmasi yang diwajibkan. Terapkan dengan `python -B $restore @options --apply $planHash`, memakai hash dari rencana yang baru diperiksa. Jika hasil menyatakan rencana berubah, buat rencana baru. Saat `applying.json` melaporkan operasi terputus, periksa keadaan repo, transkrip, dan referensi Git pemulihan yang tercatat sebelum melanjutkan. Keberhasilan mengembalikan folder, branch, cwd, dan UUID percakapan. Dari cwd tersebut gunakan `codex resume <UUID>` atau `claude --resume <UUID>`. Worktree terpisah atau riwayat yang bercabang memperoleh UUID baru agar percakapan laptop tetap tersedia.
6. Kirim receipt yang disebutkan hasil ke HP dan tunggu `VERIFIED`:

```powershell
powershell.exe -NoProfile -File $mtp -DeviceId $deviceId -ReturnAction Receipt -Archive $receiptPath
```

   Setelah USB terputus, sambungkan kembali dan kirim ulang receipt yang sama. Untuk kegagalan yang memerlukan tindakan pengguna, buat receipt teks UTF-8 `<transferId>.blocked.txt` berisi penjelasan singkat dan baris terakhir `END <transferId>`, lalu kirim ke HP. Sebutkan status pengiriman yang sebenarnya. Simpan kedua sumber, data staging dan ZIP hingga verifikasi selesai. Ikuti aturan konfirmasi setempat sebelum membersihkan path tertentu.
