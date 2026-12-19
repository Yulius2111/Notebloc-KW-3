package com.kataklik.notebloc

import android.content.Context
import android.net.Uri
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

    fun docDir(id: Long) = File(ctx.filesDir, "docs/$id")
    fun firstPage(id: Long) = File(docDir(id), "p001.jpg")
    fun cover(id: Long): File = File(docDir(id), "t001.jpg").takeIf { it.exists() } ?: firstPage(id)
    suspend fun pagesOf(id: Long): List<PageEntity> = dao.pagesOf(id)
    suspend fun importBackup(uri: Uri, progress: (String) -> Unit): ImportResult =
        NbBakImporter(ctx, AppDb.get(ctx), this).run(uri, progress)
    suspend fun exportBackup(uri: Uri, progress: (String) -> Unit): ExportResult =
        BackupExporter(ctx, this).run(uri, progress)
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

    suspend fun deleteDoc(d: DocumentEntity) = withContext(Dispatchers.IO) {
        docDir(d.id).deleteRecursively()
        dao.deletePages(listOf(d.id))
        dao.deleteDocs(listOf(d.id))
    }

    suspend fun deleteFolder(id: Long) = withContext(Dispatchers.IO) {
        val ids = listOf(id) + descendantIds(dao.allFolders(), id)
        val docs = dao.allDocs().filter { it.folderId in ids }
        docs.forEach { docDir(it.id).deleteRecursively() }
        dao.deletePages(docs.map { it.id })
        dao.deleteDocs(docs.map { it.id })
        dao.deleteFolders(ids)
    }

    /** PDF dibuat langsung dari JPEG halaman (tanpa decode), disalin ke cache/share untuk dibagikan. */
    suspend fun pdfForShare(d: DocumentEntity): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        val out = File(dir, d.title.replace(Regex("[\\\\/:*?\"<>|]"), "_") + ".pdf")
        out.outputStream().use { DocumentExporter.exportToPdf(pageFiles(d.id), it) }
        out
    }

    suspend fun exportPdfTo(d: DocumentEntity, uri: Uri) = withContext(Dispatchers.IO) {
        ctx.contentResolver.openOutputStream(uri)?.use { DocumentExporter.exportToPdf(pageFiles(d.id), it) }
    }
}
