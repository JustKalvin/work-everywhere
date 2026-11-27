# 03 · Changes dan History untuk worktree aktif

Status: ready-for-agent

Di bagian Codex dan Claude Code, buka tampilan Git untuk repo, branch, dan worktree sesi yang dipilih.

- **Changes** menampilkan file staged, unstaged, dan untracked. Jika satu file baru di-stage sebagian, tampilkan kedua diff agar pengguna dapat melihat persis baris yang akan masuk ke commit.
- **History** menampilkan daftar commit di branch, termasuk commit lokal yang belum dipush. Pilih commit untuk melihat daftar file lalu ketuk file untuk membaca diff dengan baris tambahan dan penghapusan.
- **Status push** membandingkan commit dengan branch upstream yang dilacak. Sebutkan acuannya dan bahwa hasil memakai data remote terakhir yang tersedia. Tampilkan status tersendiri bila upstream belum diatur atau referensinya belum tersedia.
- Uji repo kosong, file biner, perubahan nama file, commit awal, dan dua worktree dengan branch berbeda. Membuka tampilan ini harus mempertahankan isi file, staging, dan branch.

## Comments

27 November 2026 — Pengguna menyetujui tampilan Changes dan History untuk melihat file, diff, serta status commit terhadap upstream berdasarkan fetch terakhir.
