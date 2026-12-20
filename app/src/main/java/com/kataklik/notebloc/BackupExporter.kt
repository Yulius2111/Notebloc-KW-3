package com.kataklik.notebloc

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Ekspor sebagian: folder (beserta isinya) dan dokumen yang dipilih. null = ekspor semua. */
data class ExportSelection(val folderIds: Set<Long>, val docIds: Set<Long>)

data class ExportResult(val folders: Int, val docs: Int, val pages: Int) {
    fun report(name: String) = "Ekspor selesai:\n• $folders folder, $docs dokumen, $pages halaman\n• Berkas: $name"
}

/**
 * Ekspor = satu ZIP yang isinya HANYA data utama (gambar, nama, catatan), persis seperti struktur folder biasa
 * sehingga nanti bisa disinkronkan ke Google Drive apa adanya:
 *
 *   Resep/                         folder
 *     Kue/                         folder
 *       Brownies/                  dokumen (folder yang berisi gambar)
 *         soto.jpg                 halaman: nama berkas = nama halaman
 *         ayam.webp
 *         note/
 *           soto.txt               catatan halaman (hanya bila ada)
 *
 * Tidak ada thumbnail, backup.json, meta.json, maupun berkas txt khusus nama.
 * Urutan halaman dibawa oleh waktu-ubah entri ZIP (selisih 4 detik per halaman), lalu dibaca lagi saat impor.
 */
class BackupExporter(private val ctx: Context, private val repo: Repo) {

    private fun clean(s: String): String = PageNames.clean(s).ifEmpty { "_" }

    suspend fun run(
        uri: Uri, only: ExportSelection?, progress: (String) -> Unit,
        onCount: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): ExportResult = withContext(Dispatchers.IO) {
        val dao = AppDb.get(ctx).dao()
        val allF = dao.allFolders()
        val allD = dao.allDocs()
        val folders: List<FolderEntity>
        val docs: List<DocumentEntity>
        if (only == null) { folders = allF; docs = allD } else {
            // folder terpilih + seluruh isinya; folder induk yang tidak dipilih tidak ikut (jadi di akar ZIP)
            val sub = HashSet<Long>()
            only.folderIds.forEach { sub.add(it); sub.addAll(descendantIds(allF, it)) }
            folders = allF.filter { it.id in sub }
            docs = allD.filter { it.id in only.docIds || it.folderId in sub }
        }

        // ---- jalur folder, nama unik per induk ----
        val used = HashMap<String, HashSet<String>>()
        fun unique(parent: String, base: String): String {
            val set = used.getOrPut(parent) { HashSet() }
            var n = base; var k = 2
            while (!set.add(n.lowercase())) n = "$base ($k)".also { k++ }
            return n
        }
        val byId = folders.associateBy { it.id }
        val paths = HashMap<Long, String>()
        fun pathOf(id: Long, depth: Int = 0): String {
            paths[id]?.let { return it }
            val f = byId[id] ?: return ""
            val parent = if (f.parentId == null || depth > 100) "" else pathOf(f.parentId, depth + 1)
            val p = (if (parent.isEmpty()) "" else "$parent/") + unique(parent, clean(f.name))
            paths[id] = p
            return p
        }
        folders.sortedBy { it.id }.forEach { pathOf(it.id) }

        var nPages = 0; var nDocs = 0
        val base = 946_684_800_000L   // 2000-01-01: dasar waktu entri untuk menyimpan urutan halaman

        ctx.contentResolver.openOutputStream(uri, "w")!!.use { os ->
            ZipOutputStream(BufferedOutputStream(os, 1 shl 16)).use { z ->
                z.setLevel(1)
                for (f in folders.sortedBy { it.id }) {
                    val p = paths[f.id] ?: continue
                    val fe = ZipEntry("$p/")
                    fe.extra = FolderColorZip.extra(f.color)
                    z.putNextEntry(fe); z.closeEntry()
                }
                for ((i, d) in docs.sortedBy { it.id }.withIndex()) {
                    progress("Mengekspor dokumen ${i + 1}/${docs.size}…")
                    onCount(i, docs.size)
                    val parent = d.folderId?.let { paths[it] } ?: ""
                    val dp = (if (parent.isEmpty()) "" else "$parent/") + unique(parent, clean(d.title))
                    val files = repo.pageFiles(d.id)
                    if (files.isEmpty()) continue
                    files.forEachIndexed { k, f ->
                        put(z, "$dp/${f.name}", f, base + k * 4000L)
                        val nf = repo.noteFile(d.id, f.name)
                        if (nf.exists() && nf.length() > 0) put(z, "$dp/${PageNames.NOTE_DIR}/${nf.name}", nf, base + k * 4000L)
                        nPages++
                    }
                    nDocs++
                }
            }
        }
        ExportResult(folders.size, nDocs, nPages)
    }

    private fun put(z: ZipOutputStream, name: String, f: File, time: Long) {
        val e = ZipEntry(name)
        e.time = time
        z.putNextEntry(e)
        f.inputStream().use { it.copyTo(z, 64 * 1024) }
        z.closeEntry()
    }
}
