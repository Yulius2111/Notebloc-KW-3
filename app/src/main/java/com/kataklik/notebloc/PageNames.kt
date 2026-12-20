package com.kataklik.notebloc

import java.io.File

/**
 * Aturan berkas halaman. DATA UTAMA hanya 3: gambar, nama, catatan.
 *  - gambar  : docs/<id>/<nama>.<jpg|png|webp>      (nama berkas = nama halaman, tanpa berkas txt khusus nama)
 *  - catatan : docs/<id>/note/<nama>.txt             (hanya ada bila halaman punya catatan)
 *  - urutan  : disimpan di waktu-ubah berkas (detik ke-N = halaman ke-N), jadi folder dokumen sudah
 *              lengkap menjelaskan dirinya sendiri tanpa berkas tambahan (siap untuk sinkronisasi).
 * Thumbnail BUKAN data: dibuat sendiri oleh aplikasi dan hanya hidup di cache.
 */
object PageNames {
    const val NOTE_DIR = "note"
    /** Waktu-ubah dasar untuk urutan halaman. Halaman ke-n (mulai 0) = BASE + n * 1000 ms (+ 0..999 ms penanda versi). */
    const val ORDER_BASE = 1_500_000_000_000L

    val IMAGE_EXT = setOf("jpg", "jpeg", "png", "webp")
    private val bad = Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]")
    private val auto = Regex("""Halaman \d+( \(\d+\))?""")
    // nama bawaan kamera/galeri/WhatsApp/screenshot atau angka saja = belum diberi nama oleh pengguna
    private val camera = Regex(
        """(?i)(img|dsc|dscn|dscf|pxl|vid|mvimg|pano|burst|photo|image|scan|cam|camera|pict|picture)[ _\-]*\d[\d_\-. ()]*(wa\d+[\d_\-. ()]*)?"""
    )
    private val shot = Regex("""(?i)(screenshot|screen[ _]?shot|whatsapp (image|video)|signal|telegram)[^\\/]*\d.*""")
    private val digits = Regex("""\d{6,}([ _\-]\d+)*( \(\d+\))?""")
    private val legacy = Regex("p\\d{3}\\.jpg")

    fun isImage(f: File) = f.isFile && f.extension.lowercase() in IMAGE_EXT
    fun isLegacy(f: File) = legacy.matches(f.name)

    /** Nama aman untuk berkas/folder. Kosong setelah dibersihkan -> "". */
    fun clean(s: String): String = bad.replace(s, "_").trim().trimEnd('.').trim().take(100)

    /** Nama otomatis ("Halaman 3", IMG_2937373, 1000171071, Screenshot_…) dianggap belum diberi nama: strip judul di thumbnail tidak ditampilkan. */
    fun isAuto(stem: String): Boolean {
        val t = stem.trim()
        return auto.matches(t) || camera.matches(t) || shot.matches(t) || digits.matches(t)
    }

    /** Nama unik (tanpa membedakan huruf besar/kecil) terhadap [taken]; "x" -> "x (2)" -> "x (3)". */
    fun unique(base: String, taken: Set<String>): String {
        var n = base; var k = 2
        while (n.lowercase() in taken) n = "$base (${k++})"
        return n
    }

    fun orderTime(pos: Int, version: Int = 0) = ORDER_BASE + pos * 1000L + (version.coerceIn(0, 999))
}
