package com.kataklik.notebloc

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

fun descendantIds(fs: List<FolderEntity>, id: Long): List<Long> {
    val by = fs.groupBy { it.parentId }
    val out = ArrayList<Long>()
    val st = ArrayDeque<Long>()
    st.add(id)
    while (st.isNotEmpty()) {
        val x = st.removeAt(st.size - 1)
        by[x]?.forEach { out.add(it.id); st.add(it.id) }
    }
    return out
}

class Repo(private val ctx: Context) {
    private val dao = AppDb.get(ctx).dao()
    val folders = dao.folders()
    val docs = dao.documents()
    /** id dokumen yang minimal satu halamannya punya catatan. */
    val noteDocs = dao.docsWithNotes()

    // ====================================================================================
    //  FILE MANAGER: data utama = gambar + nama (nama berkas) + catatan (note/<nama>.txt)
    // ====================================================================================

    fun docDir(id: Long) = File(ctx.filesDir, "docs/$id")

    /** Halaman dokumen berurutan. Urutan = detik waktu-ubah berkas (lihat [PageNames]). */
    fun pageFiles(id: Long): List<File> {
        val all = docDir(id).listFiles { f -> PageNames.isImage(f) } ?: return emptyList()
        // berkas lama pNNN.jpg (sebelum migrasi selesai) tetap urut sesuai nomornya
        if (all.any { PageNames.isLegacy(it) }) return all.sortedBy { it.name }
        return all.sortedWith(compareBy<File>({ it.lastModified() / 1000 }, { it.name.lowercase() }))
    }

    fun noteFile(id: Long, imageName: String) =
        File(docDir(id), "${PageNames.NOTE_DIR}/${imageName.substringBeforeLast('.')}.txt")

    /** Catat "sudah dihapus" untuk sinkron Drive (hanya berpengaruh bila berkasnya pernah diupload). */
    private suspend fun tomb(label: String, vararg keys: String) {
        val now = System.currentTimeMillis()
        keys.forEach { dao.putTomb(SyncTomb(it, label, now)) }
    }

    private fun writeNoteFile(id: Long, imageName: String, note: String) {
        val nf = noteFile(id, imageName)
        if (note.isBlank()) { nf.delete(); return }
        nf.parentFile?.mkdirs()
        nf.writeText(note)
    }

    /** Tambah berkas gambar ke dokumen dengan nama [stem] (dibuat unik). Mengembalikan berkas hasil. */
    fun placePage(dir: File, stem: String, src: File, pos: Int, move: Boolean = true): File {
        val ext = ImageCodec.sniffExt(src)
        val taken = dir.listFiles { f -> PageNames.isImage(f) }?.map { it.nameWithoutExtension.lowercase() }?.toSet() ?: emptySet()
        val name = PageNames.unique(PageNames.clean(stem).ifBlank { "Halaman ${pos + 1}" }, taken)
        val dst = File(dir, "$name.$ext")
        dir.mkdirs()
        if (move) moveFile(src, dst) else src.copyTo(dst, overwrite = true)
        dst.setLastModified(PageNames.orderTime(pos))
        return dst
    }

    private fun moveFile(from: File, to: File) {
        if (!from.renameTo(to)) { from.copyTo(to, overwrite = true); from.delete() }
    }

    // ---------- thumbnail: dibuat sendiri, hanya di cache, tidak pernah ikut data / ekspor ----------

    private val thumbDir get() = File(ctx.cacheDir, "thumbs").apply { mkdirs() }
    /** Thumbnail pilihan pengguna (satu berkas di cache). Hilang (cache dibersihkan) = kembali otomatis. */
    fun customCover(id: Long) = File(thumbDir, "${id}_c.jpg")
    private fun clearThumbs(id: Long) {
        thumbDir.listFiles { f -> f.name.startsWith("${id}_") }?.forEach { it.delete() }
    }

    /** Thumbnail dokumen: pilihan pengguna, atau otomatis dari halaman pertama (dibuat saat pertama kali perlu). */
    suspend fun cover(id: Long): File? = withContext(Dispatchers.IO) {
        customCover(id).takeIf { it.exists() } ?: autoThumb(id)
    }

    private fun autoThumb(id: Long): File? {
        val first = pageFiles(id).firstOrNull() ?: return null
        val stamp = Integer.toHexString("${first.name}|${first.length()}|${first.lastModified()}".hashCode())
        val out = File(thumbDir, "${id}_a_$stamp.jpg")
        if (out.exists()) return out
        thumbDir.listFiles { f -> f.name.startsWith("${id}_a_") }?.forEach { it.delete() }
        return if (makeThumb(first, out)) out else first
    }

    /** Thumbnail persegi (potong tengah, maks 400 px) -> JPEG kecil. */
    private fun makeThumb(src: File, out: File): Boolean = runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(src.path, o)
        var s = 1
        while (o.outWidth / (s * 2) >= 400 && o.outHeight / (s * 2) >= 400) s *= 2
        val b = BitmapFactory.decodeFile(src.path, BitmapFactory.Options().apply { inSampleSize = s })
            ?: return@runCatching false
        val side = minOf(b.width, b.height)
        val sq = Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side)
        val t = minOf(400, side)
        val sc = if (t != side) Bitmap.createScaledBitmap(sq, t, t, true) else sq
        val tmp = File(out.path + ".tmp")
        tmp.outputStream().use { sc.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        tmp.renameTo(out)
        if (sc !== sq) sc.recycle()
        if (sq !== b) sq.recycle()
        b.recycle()
        out.exists()
    }.getOrDefault(false)

    suspend fun pagesOf(id: Long): List<PageEntity> = dao.pagesOf(id)
    suspend fun importBackup(uri: Uri, progress: (String) -> Unit): ImportResult =
        NbBakImporter(ctx, AppDb.get(ctx), this).run(uri, progress)
    suspend fun exportBackup(
        uri: Uri, only: ExportSelection?, progress: (String) -> Unit,
        onCount: (Int, Int) -> Unit = { _, _ -> }
    ): ExportResult = BackupExporter(ctx, this).run(uri, only, progress, onCount)

    suspend fun createFolder(name: String, parent: Long?, color: Int) =
        dao.insertFolder(FolderEntity(name = name.trim(), parentId = parent, color = color, createdAt = System.currentTimeMillis()))

    suspend fun updateFolder(f: FolderEntity) = dao.updateFolder(f)
    suspend fun updateDoc(d: DocumentEntity) = dao.updateDoc(d)

    /** Simpan hasil scan: tiap halaman jadi berkas bernama "Halaman N" (bisa diganti nama sesukanya). */
    suspend fun saveScan(pages: List<Uri>, pdf: Uri?, folderId: Long?): Long = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val id = dao.insertDoc(DocumentEntity(title = "", folderId = folderId, pageCount = pages.size, sizeBytes = 0, createdAt = now))
        val dir = docDir(id)
        dir.mkdirs()
        val rows = ArrayList<PageEntity>()
        pages.forEachIndexed { i, u ->
            val tmp = File(dir, "import.tmp")
            ctx.contentResolver.openInputStream(u)!!.use { inp -> tmp.outputStream().use { o -> inp.copyTo(o) } }
            val f = placePage(dir, "Halaman ${i + 1}", tmp, i)
            rows.add(PageEntity(docId = id, idx = i + 1, fileName = f.name, createdAt = now, modifiedAt = now))
        }
        dao.insertPages(rows)
        val size = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        dao.updateDoc(DocumentEntity(id, "Document $id", folderId, pages.size, size, now))
        id
    }

    // ---------- Tempat sampah (30 hari, lalu hapus permanen) ----------

    val trashedFolders = dao.trashedFolders()
    val trashedDocs = dao.trashedDocs()

    /** Hapus = pindah ke Tempat sampah (berkas gambar tetap utuh sampai dihapus permanen). */
    suspend fun deleteDoc(d: DocumentEntity) = withContext(Dispatchers.IO) {
        dao.markDocs(listOf(d.id), System.currentTimeMillis())
    }

    suspend fun deleteFolder(id: Long) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val ids = listOf(id) + descendantIds(dao.allFolders(), id)
        val docs = dao.allDocs().filter { it.folderId in ids }
        ids.chunked(400).forEach { dao.markFolders(it, now) }
        docs.map { it.id }.chunked(400).forEach { dao.markDocs(it, now) }
    }

    suspend fun restoreDoc(d: DocumentEntity) = withContext(Dispatchers.IO) {
        val fid = d.folderId
        val folderOk = fid == null || dao.everyFolder().any { it.id == fid && it.deletedAt == null }
        // folder asalnya masih di sampah / sudah tiada -> pulihkan ke akar
        dao.updateDoc(d.copy(deletedAt = null, folderId = if (folderOk) fid else null))
    }

    suspend fun restoreFolder(f: FolderEntity) = withContext(Dispatchers.IO) {
        val t = f.deletedAt ?: return@withContext
        val every = dao.everyFolder()
        val byId = every.associateBy { it.id }
        val sub = descendantIds(every, f.id).filter { byId[it]?.deletedAt == t }
        val pid = f.parentId
        val parentOk = pid == null || (byId[pid] != null && byId[pid]?.deletedAt == null)
        dao.updateFolder(f.copy(deletedAt = null, parentId = if (parentOk) pid else null))
        val folderIds = listOf(f.id) + sub
        val docs = dao.everyDoc().filter { it.folderId in folderIds && it.deletedAt == t }
        sub.chunked(400).forEach { dao.markFolders(it, null) }
        docs.map { it.id }.chunked(400).forEach { dao.markDocs(it, null) }
    }

    private suspend fun wipeDocs(docs: List<DocumentEntity>) {
        docs.forEach { tomb(it.title, "d:${it.id}"); docDir(it.id).deleteRecursively(); clearThumbs(it.id) }
        val ids = docs.map { it.id }
        ids.chunked(400).forEach { dao.deletePages(it); dao.deleteDocs(it) }
    }

    suspend fun purgeDoc(d: DocumentEntity) = withContext(Dispatchers.IO) { wipeDocs(listOf(d)) }

    suspend fun purgeFolder(f: FolderEntity) = withContext(Dispatchers.IO) {
        val every = dao.everyFolder()
        val ids = listOf(f.id) + descendantIds(every, f.id)
        ids.forEach { tomb(f.name, "f:$it") }
        wipeDocs(dao.everyDoc().filter { it.folderId in ids })
        ids.chunked(400).forEach { dao.deleteFolders(it) }
    }

    suspend fun emptyTrash() = withContext(Dispatchers.IO) {
        val fs = dao.everyFolder().filter { it.deletedAt != null }
        val top = fs.filter { f -> fs.none { it.id == f.parentId } }
        top.forEach { purgeFolder(it) }
        wipeDocs(dao.everyDoc().filter { it.deletedAt != null })
    }

    /** Hapus permanen item yang sudah > 30 hari di Tempat sampah. Dipanggil saat aplikasi dibuka. */
    suspend fun purgeExpired(): Int = withContext(Dispatchers.IO) {
        val cutoff = System.currentTimeMillis() - TRASH_MS
        var n = 0
        dao.everyFolder().filter { (it.deletedAt ?: Long.MAX_VALUE) < cutoff }.forEach {
            if (dao.everyFolder().any { x -> x.id == it.id }) { purgeFolder(it); n++ }
        }
        val docs = dao.everyDoc().filter { (it.deletedAt ?: Long.MAX_VALUE) < cutoff }
        if (docs.isNotEmpty()) { wipeDocs(docs); n += docs.size }
        n
    }

    companion object {
        const val TRASH_DAYS = 30
        const val TRASH_MS = TRASH_DAYS * 24L * 60 * 60 * 1000
    }

    /** PDF dibuat langsung dari JPEG halaman (tanpa decode), disalin ke cache/share untuk dibagikan. */
    suspend fun pdfForShare(d: DocumentEntity, uniqueName: Boolean = false): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        val out = File(dir, d.title.replace(Regex("[\\\\/:*?\"<>|]"), "_") + (if (uniqueName) "_${d.id}" else "") + ".pdf")
        out.outputStream().use { DocumentExporter.exportToPdf(pageFiles(d.id), it) }
        out
    }

    /** Jadikan halaman ke-[pageIdx] (mulai 0) sebagai thumbnail dokumen. Hanya disimpan di cache aplikasi. */
    suspend fun setCover(d: DocumentEntity, pageIdx: Int) = withContext(Dispatchers.IO) {
        val src = pageFiles(d.id).getOrNull(pageIdx) ?: return@withContext
        val dst = customCover(d.id)
        dst.delete()
        makeThumb(src, dst)
        touch(d)
    }

    /** Simpan urutan manual folder & dokumen (indeks tampil + 1; 0 = belum diatur). */
    suspend fun saveOrder(folderIds: List<Long>, docIds: List<Long>) = withContext(Dispatchers.IO) {
        AppDb.get(ctx).withTransaction {
            folderIds.forEachIndexed { i, id -> dao.setFolderPos(id, i + 1) }
            docIds.forEachIndexed { i, id -> dao.setDocPos(id, i + 1) }
        }
    }

    /** Susun ulang halaman. order[posisiBaru] = indeks lama (mulai 0). Hanya mengubah waktu-ubah berkas (= urutan). */
    suspend fun reorderPages(d: DocumentEntity, order: List<Int>) = withContext(Dispatchers.IO) {
        val files = pageFiles(d.id)
        if (order.size != files.size || order.sorted() != files.indices.toList()) return@withContext
        val ver = (System.currentTimeMillis() % 1000).toInt()   // penanda versi: kunci cache gambar berubah
        order.forEachIndexed { pos, old -> files[old].setLastModified(PageNames.orderTime(pos, ver)) }
        touch(d)
    }

    /** Hapus halaman ke-[pageIdx] (mulai 0) PERMANEN. true = itu halaman terakhir, dokumen dipindah ke Tempat sampah. */
    suspend fun deletePage(d: DocumentEntity, pageIdx: Int): Boolean = withContext(Dispatchers.IO) {
        val files = pageFiles(d.id)
        if (pageIdx !in files.indices) return@withContext false
        val now = System.currentTimeMillis()
        if (files.size <= 1) {
            dao.markDocs(listOf(d.id), now)
            return@withContext true
        }
        val f = files[pageIdx]
        noteFile(d.id, f.name).delete()
        f.delete()
        dao.deletePageByName(d.id, f.name)
        tomb(d.title, "p:${d.id}/${f.name}", "n:${d.id}/${f.name}")
        touch(d, pageCount = files.size - 1)
        false
    }

    /** Timpa gambar halaman ke-[pageIdx] (mulai 0) dengan hasil crop ulang / markup. Nama & urutan tetap. */
    suspend fun replacePage(d: DocumentEntity, pageIdx: Int, bmp: Bitmap, quality: Int = 92) = withContext(Dispatchers.IO) {
        val f = pageFiles(d.id).getOrNull(pageIdx) ?: return@withContext
        val dir = docDir(d.id)
        val tmp = File(dir, "page.tmp")
        tmp.writeBytes(ImageCodec.encode(bmp, OutFormat.JPG, quality))
        val old = f.lastModified()
        val dst = File(dir, f.nameWithoutExtension + ".jpg")
        f.delete()
        tmp.renameTo(dst)
        // slot urutan (detik) tetap; ms naik 1 supaya cache gambar tahu berkasnya berubah
        dst.setLastModified(old / 1000 * 1000 + ((old % 1000) + 1) % 1000)
        val now = System.currentTimeMillis()
        val e = dao.pagesOf(d.id).firstOrNull { it.fileName == f.name }
        if (e != null) dao.updatePages(listOf(e.copy(fileName = dst.name, width = bmp.width, height = bmp.height, modifiedAt = now)))
        if (f.name != dst.name) tomb(d.title, "p:${d.id}/${f.name}")
        touch(d)
    }

    private suspend fun rowFor(d: DocumentEntity, name: String, pos: Int): PageEntity? =
        dao.pagesOf(d.id).firstOrNull { it.fileName == name }

    /** Simpan catatan halaman ke-[pageIdx] (mulai 0): berkas note/<nama>.txt (data) + salinan di database (untuk pencarian). */
    suspend fun saveNote(d: DocumentEntity, pageIdx: Int, note: String) = withContext(Dispatchers.IO) {
        val f = pageFiles(d.id).getOrNull(pageIdx) ?: return@withContext
        val now = System.currentTimeMillis()
        writeNoteFile(d.id, f.name, note)
        if (note.isBlank()) tomb(d.title, "n:${d.id}/${f.name}")
        val e = rowFor(d, f.name, pageIdx)
        if (e != null) dao.updatePages(listOf(e.copy(note = note, modifiedAt = now)))
        else if (note.isNotBlank()) dao.insertPages(
            listOf(PageEntity(docId = d.id, idx = pageIdx + 1, note = note, fileName = f.name, createdAt = d.createdAt, modifiedAt = now))
        )
        touch(d)
    }

    /** Ganti nama halaman ke-[pageIdx] (mulai 0) = ganti nama berkasnya (+ berkas catatannya). false = nama tidak valid. */
    suspend fun savePageTitle(d: DocumentEntity, pageIdx: Int, title: String): Boolean = withContext(Dispatchers.IO) {
        val f = pageFiles(d.id).getOrNull(pageIdx) ?: return@withContext false
        val clean = PageNames.clean(title)
        if (clean.isEmpty()) return@withContext false
        if (clean == f.nameWithoutExtension) return@withContext true
        val taken = pageFiles(d.id).filter { it != f }.map { it.nameWithoutExtension.lowercase() }.toSet()
        val stem = PageNames.unique(clean, taken)
        val dst = File(f.parentFile, "$stem.${f.extension}")
        val nf = noteFile(d.id, f.name)
        val hadNote = nf.exists()
        val text = if (hadNote) nf.readText() else ""
        if (!f.renameTo(dst)) return@withContext false
        if (hadNote) { nf.delete(); writeNoteFile(d.id, dst.name, text) }
        tomb(d.title, "p:${d.id}/${f.name}", "n:${d.id}/${f.name}")
        val e = rowFor(d, f.name, pageIdx)
        if (e != null) dao.updatePages(listOf(e.copy(fileName = dst.name, modifiedAt = System.currentTimeMillis())))
        touch(d)
        true
    }

    /** Kembali ke thumbnail otomatis. */
    suspend fun resetCover(d: DocumentEntity) = withContext(Dispatchers.IO) {
        customCover(d.id).delete()
        touch(d)
    }

    /** Perbarui modifiedAt/ukuran/jumlah halaman supaya daftar dokumen digambar ulang. */
    /** Hitung ulang jumlah halaman/ukuran dokumen dari isi foldernya. */
    suspend fun refreshDoc(d: DocumentEntity) = touch(d, pageFiles(d.id).size)

    private suspend fun touch(d: DocumentEntity, pageCount: Int? = null) {
        val size = docDir(d.id).walkTopDown().filter { it.isFile }.sumOf { it.length() }
        dao.updateDoc(d.copy(sizeBytes = size, pageCount = pageCount ?: d.pageCount, modifiedAt = System.currentTimeMillis()))
    }

    // ====================================================================================
    //  Migrasi satu kali: tata letak lama (p001.jpg, t001.jpg, cover.jpg, nama di database)
    //  -> tata letak baru (nama asli sebagai nama berkas, catatan di note/, thumbnail ke cache)
    // ====================================================================================

    /** true = ada yang dimigrasi. Aman dipanggil berulang (hanya jalan sekali). */
    suspend fun migrateLayout(): Boolean = withContext(Dispatchers.IO) {
        val sp = ctx.getSharedPreferences("layout", Context.MODE_PRIVATE)
        if (sp.getInt("v", 1) >= 2) return@withContext false
        for (d in dao.everyDoc()) runCatching { migrateDoc(d) }
        // sisa thumbnail/berkas lama yang tidak terjangkau
        sp.edit().putInt("v", 2).apply()
        true
    }

    private suspend fun migrateDoc(d: DocumentEntity) {
        val dir = docDir(d.id)
        if (!dir.exists()) return
        val legacy = dir.listFiles { f -> PageNames.isLegacy(f) }?.sortedBy { it.name } ?: emptyList()
        val rows = dao.pagesOf(d.id)
        val byIdx = rows.associateBy { it.idx }
        val usedStems = HashSet<String>()
        dir.listFiles { f -> PageNames.isImage(f) && !PageNames.isLegacy(f) }?.forEach { usedStems.add(it.nameWithoutExtension.lowercase()) }
        val upd = ArrayList<PageEntity>(); val ins = ArrayList<PageEntity>()
        legacy.forEachIndexed { pos, f ->
            val n = f.nameWithoutExtension.drop(1).toIntOrNull() ?: (pos + 1)
            val row = byIdx[n]
            val raw = row?.title?.takeIf { it.isNotBlank() }
                ?: row?.originalName?.substringAfterLast('/')?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
                ?: ""
            val stem = PageNames.unique(PageNames.clean(raw).ifBlank { "Halaman $n" }, usedStems)
            usedStems.add(stem.lowercase())
            val dst = File(dir, "$stem.${ImageCodec.sniffExt(f)}")
            if (!f.renameTo(dst)) return@forEachIndexed
            dst.setLastModified(PageNames.orderTime(pos))
            val note = row?.note.orEmpty()
            if (note.isNotBlank()) writeNoteFile(d.id, dst.name, note)
            if (row != null) upd.add(row.copy(fileName = dst.name, idx = pos + 1))
            else ins.add(PageEntity(docId = d.id, idx = pos + 1, fileName = dst.name, createdAt = d.createdAt, modifiedAt = d.createdAt))
        }
        if (upd.isNotEmpty()) dao.updatePages(upd)
        if (ins.isNotEmpty()) dao.insertPages(ins)
        // thumbnail lama tidak ikut data: thumbnail pilihan pengguna pindah ke cache, sisanya dibuang
        File(dir, "cover.jpg").takeIf { it.exists() }?.let { moveFile(it, customCover(d.id)) }
        dir.listFiles { f -> Regex("t\\d{3}\\.jpg").matches(f.name) || f.name == "doc.pdf" || f.name.endsWith(".tmp") }
            ?.forEach { it.delete() }
        touch(d)
    }
}
