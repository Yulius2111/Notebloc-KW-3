# Format .nb-bak (hasil bongkar sple.nb-bak)

TAR biasa. Isi: app_data/app.db, .version ({"versionCode":1}), .nomedia,
dan satu folder per halaman: app_data/<c_storage_path>/{result.jpg, thumbnail.jpg (480x480), process.info, etag.json}.

app.db (SQLite, user_version 7):
- document: folder DAN dokumen. i_is_directory=1 -> folder. i_directory_id = induk (0 = akar).
  i_date_trash>0 = di Sampah. i_directory_color = ARGB Int. Waktu = ms epoch.
- page: c_storage_path -> nama folder gambar, i_document_id, i_page_index (urutan), c_title, c_note,
  c_ocr, c_markup (JSON coretan: paintData), i_result_image_width/height, i_jpg_quality, i_date_trash.
- process.info: JSON parameter crop (autoDetectRect, userSelectRect, top/bottom/left/rightLines,
  colorType, enhanceType, userRotateDegree) -> disimpan mentah di kolom pages.processInfo.
- Tabel lain (paper_size, sync_*, share_log, document_group) tidak dipakai.

Catatan sample: 3316 halaman di DB tapi hanya 13 gambar ada di tar (sisanya di Sampah / tidak ikut backup).
Impor melewati item di Sampah dan halaman tanpa gambar, dan idempoten (srcId = id Notebloc).

Rencana ekspor: ZIP dengan tata letak sama (app_data/app.db + folder halaman) agar bisa diimpor balik.
