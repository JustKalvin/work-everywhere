# 02 · Pindah sesi dari laptop ke HP

Status: ready-for-agent

Pengguna memilih satu percakapan Codex atau Claude Code dari laptop, membuka repo dan branch yang sesuai di HP, lalu memberi instruksi lanjutan yang memakai konteks sebelumnya.

Setelah transfer selesai, laptop bisa dimatikan. Di HP, agent membuka percakapan yang dipilih di folder kerja tujuan. Bawa branch aktif, commit lokal yang belum dipush, perubahan staged dan unstaged, serta file untracked yang menjadi bagian pekerjaan.

Verifikasi dengan satu sesi per agent. Sebelum transfer, buat commit lokal dan stage sebagian perubahan pada satu file. Setelah laptop dimatikan, bandingkan SHA, diff staged, diff unstaged, dan isi file untracked di HP dengan kondisi laptop saat transfer. Minta agent melanjutkan perubahan menggunakan konteks percakapan sebelumnya. Gunakan login agent dan GitHub milik HP.

## Comments

27 November 2026 — Pengguna menyetujui pemindahan percakapan beserta pekerjaan lokal agar pekerjaan dapat dilanjutkan saat laptop mati.
