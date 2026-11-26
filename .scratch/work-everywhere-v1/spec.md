# Work Everywhere v1 — Codex CLI di Android

Status: ready-for-agent

## Problem Statement

Untuk mengerjakan repo GitHub dari HP, saya masih harus menyalakan laptop dan mengakses terminalnya lewat remote control. Saya ingin bisa meninggalkan laptop di rumah dalam keadaan mati, lalu bekerja dari POCO X5 5G dengan cara yang sudah saya kenal: membuka Codex CLI, mengetik permintaan, dan membiarkan agent menjalankan perintah Git dan GitHub.

## Solution

Pasang satu APK pribadi, masuk ke ChatGPT dan GitHub dari HP, lalu minta Codex mengerjakan repo. Repo, proses CLI, dan perintah Git berjalan di HP. Pemanggilan model dan operasi terhadap GitHub menggunakan internet. Pengguna dapat menjalankan beberapa sesi sekaligus, mengunci layar saat agent bekerja, dan membuka sesi yang tepat dari notifikasi ketika tugas selesai atau membutuhkan jawaban.

## User Stories

1. Sebagai pengguna Android, saya ingin memasang satu APK di POCO saya agar saya bisa mulai bekerja tanpa memasang terminal atau alat pendamping.
2. Sebagai pengguna Codex, saya ingin login ke ChatGPT lewat HP agar sesi CLI menggunakan akun saya.
3. Sebagai pemilik repo, saya ingin login ke GitHub sekali dari HP agar Git dan GitHub CLI di semua sesi dapat menggunakan izin akun saya.
4. Sebagai engineer, saya ingin memakai prompt interaktif Codex beserta perintah bawaan dan dialog izinnya agar pengalaman kerja dari laptop tetap berlaku di HP.
5. Sebagai engineer, saya ingin meminta agent mengkloning repo privat dan mengubah file lokal agar saya dapat bekerja saat laptop mati.
6. Sebagai engineer, saya ingin meminta agent memeriksa diff, melakukan commit, dan push agar saya dapat memublikasikan perubahan hanya dengan mengetik maksud saya.
7. Sebagai pengguna GitHub, saya ingin agent dapat memakai GitHub CLI dan API untuk tugas seperti membaca log Actions, membuat issue, menanggapi review, dan merge PR agar pekerjaan saya tidak dibatasi menu aplikasi.
8. Sebagai engineer, saya ingin melihat nama repo dan branch aktif agar saya tahu sasaran instruksi singkat seperti “push perubahan ini”.
9. Sebagai engineer, saya ingin membuka sesi kedua saat sesi pertama masih bekerja agar dua pekerjaan bisa berjalan paralel.
10. Sebagai engineer, saya ingin menentukan kapan agent membuat branch dan worktree agar saya dapat memisahkan pekerjaan saat diperlukan dan langsung membaca kode saat cukup membuka sesi.
11. Sebagai engineer, saya ingin menyebut dua repo dalam satu instruksi agar agent bisa menggunakan temuan dari satu repo untuk mengerjakan repo lainnya.
12. Sebagai pengguna, saya ingin kembali ke sesi terakhir beserta keluarannya saat membuka aplikasi agar saya bisa melanjutkan percakapan yang sedang berlangsung.
13. Sebagai pengguna, saya ingin agent terus bekerja saat layar terkunci agar saya bisa menyimpan HP di saku sebelum tugas selesai.
14. Sebagai pengguna, saya ingin instruksi eksplisit seperti “merge PR #42” dapat langsung dijalankan agar saya tidak harus mengotorisasi tindakan yang sama dua kali.
15. Sebagai pemilik data, saya ingin melihat target penghapusan dan memberi konfirmasi sebelum agent menghapus file, folder, atau data agar saya dapat menghentikan penghapusan yang keliru.
16. Sebagai pengguna beberapa sesi, saya ingin sesi lain tetap bekerja ketika satu sesi menunggu konfirmasi agar satu pertanyaan tidak menahan seluruh pekerjaan.
17. Sebagai pengguna, saya ingin mengetuk notifikasi selesai, gagal, atau perlu jawaban dan langsung masuk ke sesi asal agar saya bisa melihat hasil atau menjawab dengan konteks yang benar.
18. Sebagai pengguna jaringan seluler, saya ingin agent memeriksa hasil tindakan setelah koneksi pulih agar instruksi yang sudah diterima GitHub tidak menghasilkan issue atau PR ganda.

## Implementation Decisions

- Kemas shell, Codex CLI, Git, dan GitHub CLI untuk Android ARM64 dalam APK bertanda tangan. Gunakan resep build Codex untuk Termux sebagai titik awal evaluasi. Buktikan login, terminal interaktif, dan push dari satu APK di perangkat fisik sebelum memperluas implementasi ke sesi paralel.
- Jalankan Codex CLI asli dalam terminal interaktif yang mendukung input keyboard, riwayat, perintah bawaan seperti `/model`, dan dialog izin. Gunakan login perangkat ChatGPT dan login GitHub melalui browser. Hubungkan Git dan `gh` ke akun GitHub yang sama. Simpan kredensial di penyimpanan privat aplikasi dan cegah nilainya masuk ke repo atau log sesi.
- Kelola proses terminal secara terpisah dari layar aplikasi. Setiap sesi mempunyai identitas, proses Codex, direktori kerja, dan riwayat sendiri. Gunakan layanan Android untuk pekerjaan aktif yang dimulai pengguna. Simpan sesi terakhir yang dibuka dan arahkan setiap notifikasi ke identitas sesi asal.
- Membuka sesi baru di repo yang sama tidak otomatis membuat branch atau worktree. Saat pengguna meminta pemisahan, jalankan pekerjaan pada worktree dan branch masing-masing. Instruksi lintas repo menggunakan target yang disebut pengguna.
- Sediakan akses melalui Git, `gh`, dan `gh api` sesuai izin akun, kebijakan organisasi, dan proteksi branch. Instruksi eksplisit memberikan persetujuan untuk tindakan tersebut. Setiap penghapusan file, folder, atau data tetap memerlukan rincian target dan konfirmasi sebelum eksekusi. Konfirmasi hanya berlaku bagi tindakan dan sesi yang ditampilkan.
- Bedakan kegagalan yang diketahui dari tindakan yang hasilnya belum diketahui. Jika koneksi putus setelah pengiriman, periksa keadaan di GitHub saat koneksi pulih. Cocokkan SHA tujuan untuk push atau identifikasi issue/PR yang sudah terbentuk. Lanjutkan otomatis jika hasilnya jelas. Jika hasil sulit dibedakan dari tindakan lain, minta keputusan pengguna sebelum mencoba lagi.

## Testing Decisions

Gunakan satu batas pengujian utama yang sudah disepakati: APK yang terpasang pada POCO X5 5G hingga hasil yang dapat diperiksa pada repo privat uji di GitHub. Nilai apa yang dapat diamati pengguna dan pemilik repo. Aplikasi baru ini belum memiliki rangkaian tes atau pola pengujian sebelumnya.

| Skenario | Hasil yang harus bisa diamati |
|---|---|
| Instalasi dan pekerjaan pertama | Dengan laptop mati, pasang satu APK, login ke dua layanan dari HP, lalu minta Codex melakukan clone, edit, commit, dan push. File di GitHub berisi perubahan yang diminta dan SHA branch tujuan cocok dengan commit lokal. |
| Terminal dan operasi GitHub | Perintah bawaan Codex menerima input dan menampilkan hasil. Dari prompt yang sama, minta agent membaca issue dan membuka PR. Pastikan hasilnya ada pada repo yang disebut. Operasi yang ditolak oleh GitHub menampilkan alasan kegagalan. |
| Sesi dan worktree | Buka dua sesi pada repo yang sama. Membuka sesi kedua belum membuat branch atau worktree. Minta masing-masing sesi membuat worktree dan branch, mengedit file berbeda, lalu commit. Setiap commit hanya memuat perubahan tugasnya. |
| Layar terkunci dan persetujuan | Dengan dua tugas aktif, kunci HP. Sesi A menyelesaikan push saat sesi B menunggu izin untuk menghapus file uji. File tetap ada sampai pengguna mengonfirmasi. Ketuk notifikasi B dan pastikan targetnya terlihat sebelum konfirmasi. |
| Koneksi terputus | Putuskan koneksi di sekitar pengiriman tindakan, termasuk sesudah GitHub menerima pembuatan issue tetapi sebelum hasil diterima HP. Pulihkan koneksi saat layar masih terkunci. Untuk hasil yang bisa diverifikasi, tugas berlanjut dan tepat satu issue terbentuk. Untuk hasil ambigu, sesi meminta jawaban. Ulangi untuk PR dan push. |
| Navigasi dan notifikasi | Berpindah sesi, tinggalkan aplikasi, lalu buka dari ikon. Sesi terakhir, keluaran, repo, dan branch kembali terlihat. Uji notifikasi tugas selesai, gagal, dan menunggu secara terpisah, termasuk ketika sesi lain sedang ditampilkan. |
| Perilaku daya | Uji penguncian layar biasa dan Android Doze secara terpisah. Periksa waktu tindakan di GitHub untuk membuktikan pekerjaan benar-benar berjalan sebelum HP dibuka. Catat versi Android, kondisi jaringan, dan pengaturan baterai yang diperlukan pada POCO. |

## Out of Scope

Versi pertama berfokus pada Codex, satu akun ChatGPT dan satu akun GitHub, serta distribusi APK pribadi untuk Android. Integrasi Claude Code, iOS, publikasi Google Play, workspace cloud, serta penyediaan database dan Docker untuk proyek pengguna berada di luar cakupan v1.

## Further Notes

Deliverable implementasi adalah source di repositori privat `JustKalvin/work-everywhere` dan APK bertanda tangan yang dapat dipasang pribadi. Spesifikasi ini berstatus siap diimplementasikan. Pengemasan CLI dan perilaku layar terkunci masih perlu dibuktikan pada perangkat fisik. Acuan teknis untuk kedua pengujian tersebut adalah [resep paket Codex untuk Android](https://github.com/termux/termux-packages/blob/master/packages/codex/build.sh) dan [dokumentasi Android Doze](https://developer.android.com/training/monitoring-device-state/doze-standby).
