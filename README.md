# Notebloc-KW (Kotlin native)

Scanner: OpenCV (crop 8 titik, auto-deteksi sudut, filter Asli/Magic/Abu-abu/Hitam-Putih,
hilangkan bayangan, luruskan, terang/kontras, pertajam).

Setelah crop: filter utama **Asli / Magic / Abu-abu / YuliusDoc** (pilih satu) + **Pertajam** dan
**Terang/Kontras** yang bisa dipakai bersama filter mana pun. Luruskan teks berjalan otomatis di latar.
Pengaturan konsisten selama satu sesi/batch, lalu kembali ke default saat sesi scan baru dimulai.

**YuliusDoc** = filter mandiri (`YuliusDoc.kt`): kertas putih bersih + tinta tetap terbaca, live preview
langsung. Detail & riset: `research/YuliusDoc.md`.

Bulk: pilih banyak foto dari galeri (atau tambah foto kamera berulang) -> crop & filter per halaman
-> "Simpan & proses otomatis sisa" untuk memproses semua sisanya -> review (urutkan/edit/hapus) -> 1 dokumen.

Folder bersarang, cari, urut, grid/list, viewer, bagikan / simpan PDF (A4).
Build: push ke main, workflow `build.yml` menghasilkan APK.
