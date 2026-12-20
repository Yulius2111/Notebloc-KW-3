# Sinkron Google Drive: pengaturan satu kali

Kode sudah ada di aplikasi. Yang perlu dibuat sekali di Google Cloud (gratis, tanpa verifikasi karena hanya memakai
izin `drive.file`):

1. https://console.cloud.google.com -> buat proyek baru (nama bebas, mis. "Notebloc KW").
2. APIs & Services -> Library -> aktifkan **Google Drive API**.
3. APIs & Services -> OAuth consent screen -> User type **External** -> isi nama aplikasi + email -> Scopes: tambahkan
   `.../auth/drive.file` -> Test users: tambahkan email Google yang dipakai di HP.
   (Status "Testing" sudah cukup untuk pemakaian pribadi.)
4. APIs & Services -> Credentials -> Create credentials -> **OAuth client ID** -> Application type **Android**:
   - Package name: `com.kataklik.notebloc`
   - SHA-1: `55:60:64:61:BB:45:2F:3E:9A:38:1B:C9:B3:05:01:F8:27:B4:14:53`
     (sidik jari `keystore/debug.keystore` di repo; kunci ini tetap, jangan diganti)
5. Selesai. Tidak ada ID/rahasia yang ditaruh di kode.

Catatan: pada mode "Testing", izin Google kedaluwarsa tiap ~7 hari; cukup setujui lagi saat diminta.

## Perilaku

- **Backup** (HP -> Drive) ke folder `Notebloc KW Backups`: hanya yang baru/berubah diunggah; yang sudah dihapus di aplikasi
  dipindah ke folder merah `Dihapus/<tanggal>/`. Tidak pernah mengubah HP.
- **Restore** (Drive -> HP): hanya menambah. Tidak mengubah Drive. Isi `Dihapus` tidak ikut.
- **Kosongkan folder Dihapus**: hapus permanen isi `Dihapus` di Drive (dengan konfirmasi).
- Restore dan Kosongkan ada di menu samping (ikon 3 garis) -> **Backup management**. Backup tetap di menu titik tiga.
- **Peran perangkat** (Backup management): **Admin** = Backup + Restore + Kosongkan; **Client** = hanya Restore
  (menu Backup disembunyikan, Kosongkan ditolak). Bawaan: Admin. Pakai Client di perangkat kedua.
- Saat proses berjalan tampil jumlah berkas, perkiraan sisa waktu, dan nama berkas yang sedang diproses
  (terbaru di atas, bergeser ke bawah). Berkas yang sama/dilewati tidak ditampilkan, hanya yang benar-benar diunggah/diunduh. Perkiraan waktu dihitung dari laju berkas yang sudah selesai.
- Folder `Notebloc KW Backups` harus dibuat oleh aplikasi (izin drive.file hanya melihat yang dibuatnya sendiri).

- Peran **Client** membuat seluruh aplikasi berwarna abu-abu, dan judul menu samping menampilkan lencana biru "client" (Admin: "admin").
