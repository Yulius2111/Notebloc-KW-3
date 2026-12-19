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

    fun docDir(id: Long) = File(ctx.filesDir, "docs/$id")
    fun firstPage(id: Long) = File(docDir(id), "p001.jpg")
    /** Thumbnail pilihan pengguna (1 berkas per dokumen). Tidak ada = otomatis (thumbnail/halaman pertama). */
    fun customCover(id: Long) = File(docDir(id), "cover.jpg")
    fun cover(id: Long): File =
        customCover(id).takeIf { it.exists() }
            ?: File(docDir(id), "t001.jpg").takeIf { it.exists() }
            ?: firstPage(id)
    suspend fun pagesOf(id: Long): List<PageEntity> = dao.pagesOf(id)
    suspend fun importBackup(uri: Uri, progress: (String) -> Unit): ImportResult =
        NbBakImporter(ctx, AppDb.get(ctx), this).run(uri, progress)
    suspend fun exportBackup(
        uri: Uri, only: ExportSelection?, progress: (String) -> Unit,
        onCount: (Int, Int) -> Unit = { _, _ -> }
    ): ExportResult = BackupExporter(ctx, this).run(uri, only, progress, onCount)
    fun pageFiles(id: Long): List<File> =
        docDir(id).listFiles { f -> Regex("p\\d{3}\\.jpg").matches(f.name) }?.sortedBy { it.name } ?: emptyList()

    private fun copy(u: Uri, f: File) {
        ctx.contentResolver.openInputStream(u)!!.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
    }

    suspend fun createFolder(name: String, parent: Long?, color: Int) =
        dao.insertFolder(FolderEntity(name = name.trim(), parentId = parent, color = color, createdAt = System.currentTimeMillis()))

    suspend fun updateFolder(f: FolderEntity) = dao.updateFolder(f)
    suspend fun updateDoc(d: DocumentEntity) = dao.updateDoc(d)

    suspend fun saveScan(pages: List<Uri>, pdf: Uri?, folderId: Long?): Long = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val id = dao.insertDoc(DocumentEntity(title = "", folderId = folderId, pageCount = pages.size, sizeBytes = 0, createdAt = now))
        val dir = docDir(id)
        dir.mkdirs()
        pages.forEachIndexed { i, u -> copy(u, File(dir, "p%03d.jpg".format(i + 1))) }
        if (pdf != null) runCatching { copy(pdf, File(dir, "doc.pdf")) }
        val size = dir.listFiles()?.sumOf { it.length() } ?: 0L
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
        docs.forEach { docDir(it.id).deleteRecursively() }
        val ids = docs.map { it.id }
        ids.chunked(400).forEach { dao.deletePages(it); dao.deleteDocs(it) }
    }

    suspend fun purgeDoc(d: DocumentEntity) = withContext(Dispatchers.IO) { wipeDocs(listOf(d)) }

    suspend fun purgeFolder(f: FolderEntity) = withContext(Dispatchers.IO) {
        val every = dao.everyFolder()
        val ids = listOf(f.id) + descendantIds(every, f.id)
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

    /** Jadikan halaman ke-[pageIdx] (mulai 0) sebagai thumbnail dokumen. Disimpan sebagai satu berkas cover.jpg. */
    suspend fun setCover(d: DocumentEntity, pageIdx: Int) = withContext(Dispatchers.IO) {
        val src = pageFiles(d.id).getOrNull(pageIdx) ?: return@withContext
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(src.path, o)
        var s = 1
        while (o.outWidth / (s * 2) >= 500 && o.outHeight / (s * 2) >= 500) s *= 2
        val b = BitmapFactory.decodeFile(src.path, BitmapFactory.Options().apply { inSampleSize = s })
            ?: return@withContext
        val tmp = File(docDir(d.id), "cover.tmp")
        tmp.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        b.recycle()
        val dst = customCover(d.id)
        dst.delete()
        tmp.renameTo(dst)
        touch(d)
    }

    /** Simpan urutan manual folder & dokumen (indeks tampil + 1; 0 = belum diatur). */
    suspend fun saveOrder(folderIds: List<Long>, docIds: List<Long>) = withContext(Dispatchers.IO) {
        AppDb.get(ctx).withTransaction {
            folderIds.forEachIndexed { i, id -> dao.setFolderPos(id, i + 1) }
            docIds.forEachIndexed { i, id -> dao.setDocPos(id, i + 1) }
        }
    }

    /** Susun ulang halaman. order[posisiBaru] = indeks lama (mulai 0). Berkas p/t di-rename, idx di DB diperbarui. */
    suspend fun reorderPages(d: DocumentEntity, order: List<Int>) = withContext(Dispatchers.IO) {
        val dir = docDir(d.id)
        val files = pageFiles(d.id)
        if (order.size != files.size || order.sorted() != files.indices.toList()) return@withContext
        val ents = dao.pagesOf(d.id).associateBy { it.idx }
        files.indices.forEach { i ->
            File(dir, "p%03d.jpg".format(i + 1)).renameTo(File(dir, "tmp_p$i"))
            File(dir, "t%03d.jpg".format(i + 1)).takeIf { it.exists() }?.renameTo(File(dir, "tmp_t$i"))
        }
        val now = System.currentTimeMillis()
        order.forEachIndexed { pos, old ->
            val p = File(dir, "p%03d.jpg".format(pos + 1))
            File(dir, "tmp_p$old").renameTo(p)
            p.setLastModified(now + pos)   // cap waktu unik: cache gambar tidak salah tampil
            File(dir, "tmp_t$old").takeIf { it.exists() }?.renameTo(File(dir, "t%03d.jpg".format(pos + 1)))
        }
        val upd = order.mapIndexedNotNull { pos, old -> ents[old + 1]?.copy(idx = pos + 1) }
        AppDb.get(ctx).withTransaction { dao.updatePages(upd) }
        touch(d)
    }

    /** Hapus halaman ke-[pageIdx] (mulai 0) PERMANEN. true = itu halaman terakhir, dokumen dipindah ke Tempat sampah. */
    suspend fun deletePage(d: DocumentEntity, pageIdx: Int): Boolean = withContext(Dispatchers.IO) {
        val dir = docDir(d.id)
        val files = pageFiles(d.id)
        if (pageIdx !in files.indices) return@withContext false
        val now = System.currentTimeMillis()
        if (files.size <= 1) {
            dao.markDocs(listOf(d.id), now)
            return@withContext true
        }
        files[pageIdx].delete()
        File(dir, "t%03d.jpg".format(pageIdx + 1)).delete()
        for (j in pageIdx + 1 until files.size) {
            val dst = File(dir, "p%03d.jpg".format(j))
            files[j].renameTo(dst)
            dst.setLastModified(now + j)   // cap waktu unik: cache gambar tidak salah tampil
            File(dir, "t%03d.jpg".format(j + 1)).takeIf { it.exists() }?.renameTo(File(dir, "t%03d.jpg".format(j)))
        }
        val ents = dao.pagesOf(d.id)
        AppDb.get(ctx).withTransaction {
            dao.deletePage(d.id, pageIdx + 1)
            val shift = ents.filter { it.idx > pageIdx + 1 }.map { it.copy(idx = it.idx - 1) }
            if (shift.isNotEmpty()) dao.updatePages(shift)
        }
        val size = dir.listFiles()?.sumOf { it.length() } ?: d.sizeBytes
        dao.updateDoc(d.copy(pageCount = files.size - 1, sizeBytes = size, modifiedAt = now))
        false
    }

    /** Timpa gambar halaman ke-[pageIdx] (mulai 0) dengan hasil crop ulang / markup. */
    suspend fun replacePage(d: DocumentEntity, pageIdx: Int, bmp: Bitmap, quality: Int = 92) = withContext(Dispatchers.IO) {
        val f = pageFiles(d.id).getOrNull(pageIdx) ?: return@withContext
        val dir = docDir(d.id)
        val tmp = File(dir, "page.tmp")
        tmp.writeBytes(ImageCodec.encode(bmp, OutFormat.JPG, quality))
        f.delete()
        tmp.renameTo(f)
        val now = System.currentTimeMillis()
        f.setLastModified(now)
        // thumbnail lama (t001.jpg dst.) sudah tidak cocok; dihapus supaya otomatis memakai halaman
        File(dir, "t%03d.jpg".format(pageIdx + 1)).delete()
        val e = dao.pagesOf(d.id).firstOrNull { it.idx == pageIdx + 1 }
        if (e != null) dao.updatePages(listOf(e.copy(width = bmp.width, height = bmp.height, modifiedAt = now)))
        touch(d)
    }

    /** Simpan catatan halaman ke-[pageIdx] (mulai 0). */
    suspend fun saveNote(d: DocumentEntity, pageIdx: Int, note: String) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val e = dao.pagesOf(d.id).firstOrNull { it.idx == pageIdx + 1 }
        if (e != null) dao.updatePages(listOf(e.copy(note = note, modifiedAt = now)))
        else if (note.isNotBlank()) dao.insertPages(
            listOf(PageEntity(docId = d.id, idx = pageIdx + 1, note = note, createdAt = d.createdAt, modifiedAt = now))
        )
        touch(d)
    }

    /** Kembali ke thumbnail otomatis. */
    suspend fun resetCover(d: DocumentEntity) = withContext(Dispatchers.IO) {
        customCover(d.id).delete()
        touch(d)
    }

    /** Perbarui modifiedAt/ukuran supaya daftar dokumen digambar ulang dengan thumbnail baru. */
    private suspend fun touch(d: DocumentEntity) {
        val size = docDir(d.id).listFiles()?.sumOf { it.length() } ?: d.sizeBytes
        dao.updateDoc(d.copy(sizeBytes = size, modifiedAt = System.currentTimeMillis()))
    }
}
