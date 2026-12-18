# Riset filter YuliusDoc

Tujuan: hasil ala Notebloc/CamScanner. Kertas putih murni, bayangan hilang, tinta tetap terbaca.
Filter berjalan setelah crop 8 titik sebagai salah satu filter utama (sejajar Asli/Magic/Abu-abu), dipakai untuk live preview dan hasil simpan (juga "proses otomatis sisa"). `YuliusDoc.kt` mandiri: tidak bergantung kode proyek lain dan mengembalikan gambar asli bila gagal.

Catatan: kolom "enhanceColor lama" di tabel bawah adalah filter "Dokumen" lama yang sudah dihapus dari aplikasi.

## Dari catatan awal ke pipeline final

| Teknik di catatan | Masalah yang ketemu saat diuji | Perbaikan di YuliusDoc |
|---|---|---|
| Blur besar lalu bagi (background division) | Blur 15-41 px di resolusi penuh lambat dan beda hasil antara preview dan simpan. Blok gelap/foto dianggap "latar" lalu **diputihkan** | Estimasi di salinan 480 px (closing 9 px menghapus tinta, resolusi-independen). Area non-kertas (jauh lebih gelap dari sekitar, atau warna jenuh seperti stabilo) **diisi dari kertas di sekelilingnya** (normalized convolution 3 skala) |
| Adaptive threshold | Dipakai sebagai hasil akhir -> tinta berwarna & foto hilang; garis tepi bayangan terbaca sebagai "tinta" | Dipakai hanya sebagai **masker** = adaptive ∪ piksel gelap (<185) ∪ piksel jenuh (S>70). Hasil = warna asli di masker, putih di luar masker |
| CLAHE di LAB | Memperkuat noise kertas | Clip rendah (1.5) dan noise di luar masker dibuang oleh masker |
| Morfologi pembersih | Opening mematikan goresan 1 px | Diganti penyaringan komponen: bintik < w*h/600000 px (min 3) dibuang, dilasi 3x3 + blur 3x3 di tepi |
| (baru) | Kertas bernoda tinta tetap abu-abu | Kurva nada: titik putih 236, gamma 1.35 (pensil tipis lebih gelap, kertas putih) |

## Hasil uji (dokumen sintetis berbayangan: gradasi cahaya, bayangan lunak, bayangan keras, noise sensor)

Jalankan ulang: `python3 make_synthetic_doc.py` lalu panggil `yuliusdoc()` di `yuliusdoc_prototype.py`.

| | Input | `enhanceColor` lama | YuliusDoc |
|---|---|---|---|
| Kertas kosong, rata-rata | 173.5 | 221.3 | **255.0** |
| Piksel putih murni (>=250) | 0% | 2.7% | **100%** |
| Kontras pensil tipis | 100 | 155 | 168 |
| Lingkaran abu-abu dalam blok gelap (asli 150) | 98 | 206 | **141** |
| Stabilo kuning | kusam | pudar | kuning terjaga |

Preview 1280 px vs hasil 12 MP (diperkecil): selisih rata-rata 1.57 dari 255, jadi tampilan preview = hasil simpan.

Waktu prototipe (CPU desktop): ±170 ms untuk 1.2 MP, ±770 ms untuk 12 MP. Di HP lebih lambat, karena itu preview
memakai job yang dibatalkan setiap toggle dan indikator proses di tombol.

## Batas yang diketahui
- Tepi bayangan **sangat keras** (rasio < 0.6) masih meninggalkan garis tipis (kontras ±205 dari 255).
- Foto berwarna di tengah dokumen sedikit lebih gelap (gamma 1.35). Matikan YuliusDoc untuk halaman foto.
- Kode Kotlin belum dibangun/diuji di perangkat; prototipe Python memakai parameter yang sama.
