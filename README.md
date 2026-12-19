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

## Versi 0.8 (zip v8)

- **Mesin SmartCropper dibuang.** Deteksi sudut = OpenCV kita, tampilan crop = 8 titik kita.
  Pegangan berbentuk cincin (tengah transparan), area di luar kotak digelapkan, di dalam tetap warna asli.
- **Tempat sampah**: hapus dokumen/folder -> masuk Tempat sampah (menu samping), bisa Pulihkan / Hapus permanen /
  Kosongkan; otomatis dihapus permanen setelah 30 hari.
- **Cek integritas backup**: `backup.json` menyimpan checksum SHA-256 semua berkas; saat impor ZIP diverifikasi,
  ZIP rusak/terpotong ditolak sebelum ada data yang diubah. `backup.json` ditulis paling akhir (penanda ekspor selesai).
- **Ekspor terhenti** (force close dll.): saat aplikasi dibuka lagi muncul popup (tombol ✕) + notifikasi bila diizinkan.
  Kalau ekspor gagal tertangkap, ZIP setengah jadi otomatis dibatalkan.
- **Format hasil** (chip paling ujung setelah crop): JPG (bawaan) / PNG / WebP + kualitas, info ukuran langsung,
  pembanding Asli vs Hasil ala Squoosh (cubit = zoom, geser, tarik garis tengah, ketuk 2x = 1x/3x).
- Impor ZIP hasil ekspor kita sendiri tetap didukung (menu samping -> Impor backup).

### Penomoran versi
Mulai ZIP v10: nomor ZIP = versi APK (versionCode dan versionName sama, mis. 10). Workflow TIDAK menaikkan versi
lagi (main.yml harus diganti manual di repo sekali). Setiap ZIP baru: naikkan angka itu di app/build.gradle.kts.

## Versi 0.9 (zip v9)

- **Mode pilih ganda**: tahan folder/dokumen -> muncul checkbox, "N dipilih", PILIH SEMUA / BATAL PILIH SEMUA.
  Bilah bawah: Hapus (ke Tempat sampah), Pindahkan, Bagikan (PDF; banyak dokumen = beberapa PDF), Lainnya:
  Ganti nama (hanya bila satu item dipilih) dan Ekspor (ZIP hanya item terpilih, folder ikut isinya).

## Versi 11 (zip v11)

- **Buka dokumen = grid halaman** (2 kolom, seperti Notebloc asli): tiap kotak menampilkan thumbnail halaman + nomor,
  tanggal, dan ukuran. Ketuk satu halaman -> viewer yang bisa digeser, langsung di halaman yang diketuk.
  Tombol kembali: viewer -> grid -> daftar dokumen.
- **Ganti thumbnail**: menu titik tiga dokumen (di bawah Hapus). Thumbnail dokumen otomatis (halaman pertama);
  opsi ini untuk menggantinya: ketuk halaman yang diinginkan, atau **OTOMATIS** untuk kembali ke bawaan.
  Disimpan sebagai satu berkas `cover.jpg` per dokumen.
- **Ekspor/impor**: thumbnail pilihan masuk ke folder `thumbnail/` dokumen (`_doc_cover.jpg`) bersama `meta.json`
  (kunci `"cover"`), dan dipulihkan saat impor. Backup lama tanpa kunci ini tetap bisa diimpor.
- Viewer: judul diperkecil (maks. 2 baris) supaya nama dokumen terbaca; tombol **Simpan PDF** dihapus (pakai Bagikan).

## Versi 12 (zip v12)

- **Ekspor**: bar kemajuan di dasar layar (ujung ke ujung) + teks "Perkiraan sisa: ±N menit", dan notifikasi
  berjalan dengan bar kemajuan + perkiraan sisa waktu (selesai -> notifikasi "Ekspor selesai").
- **Selama ekspor/impor layar terkunci**: sentuhan, geser (menu samping) dan tombol kembali diabaikan.
- **Menu samping** (ikon 3 garis) lebarnya 300dp seperti Notebloc asli, tidak memenuhi seluruh layar.
