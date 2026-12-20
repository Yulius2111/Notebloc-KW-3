package com.kataklik.notebloc

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

data class ImportResult(
    val folders: Int = 0,
    val docs: Int = 0,
    val pages: Int = 0,
    val withNote: Int = 0,
    val withOcr: Int = 0,
    val withMarkup: Int = 0,
    val skippedTrash: Int = 0,
    val skippedMissingImage: Int = 0,
    val skippedEmptyDocs: Int = 0,
    val skippedExisting: Int = 0,
    /** Berkas yang lolos cek checksum; -1 = backup lama tanpa checksum; -2 = tidak berlaku. */
    val verified: Int = -2
) {
    fun report(): String = buildString {
        append("Impor selesai:\n")
        append("• $folders folder, $docs dokumen, $pages halaman\n")
        append("• Catatan: $withNote, teks OCR: $withOcr, coretan: $withMarkup (tersimpan)\n")
        if (verified >= 0) append("• Integritas: $verified berkas diverifikasi, checksum SHA-256 cocok semua\n")
        if (verified == -1) append("• Backup lama tanpa checksum (integritas tidak bisa diverifikasi)\n")
        if (skippedExisting > 0) append("• $skippedExisting item sudah ada (dilewati)\n")
        if (skippedTrash > 0) append("• $skippedTrash item di Sampah (dilewati)\n")
        if (skippedMissingImage > 0) append("• $skippedMissingImage halaman tanpa gambar di backup (dilewati)\n")
        if (skippedEmptyDocs > 0) append("• $skippedEmptyDocs dokumen kosong (dilewati)")
    }.trimEnd()
}

/**
 * Impor backup Notebloc (.nb-bak). Formatnya TAR biasa (hasil riset sample sple.nb-bak):
 *   app_data/app.db                      SQLite: tabel document (folder + dokumen), page
 *   app_data/<c_storage_path>/result.jpg halaman hasil olahan
 *   app_data/<c_storage_path>/thumbnail.jpg, process.info (JSON parameter crop), etag.json
 * Folder = baris document dengan i_is_directory=1; induk di i_directory_id (0 = akar).
 * ZIP dan gzip juga dikenali, supaya hasil ekspor ZIP kita sendiri bisa dibaca lagi.
 */
class NbBakImporter(private val ctx: Context, private val db: AppDb, private val repo: Repo) {
    /** Warna folder dari entri folder ZIP ekspor kita: jalur relatif -> warna. */
    private val zipColors = HashMap<String, Int>()


    private class DocRow(
        val id: Long, val title: String, val created: Long, val modified: Long,
        val isDir: Boolean, val parent: Long, val trash: Long, val color: Int
    )

    private class PageRow(
        val id: Long, val storage: String, val created: Long, val modified: Long, val index: Long,
        val docId: Long, val original: String, val width: Int, val height: Int,
        val ocr: String, val note: String, val title: String, val quality: Int,
        val trash: Long, val markup: String?
    )

    suspend fun run(uri: Uri, progress: (String) -> Unit): ImportResult = withContext(Dispatchers.IO) {
        val tmp = File(ctx.filesDir, "import_tmp")
        tmp.deleteRecursively()
        tmp.mkdirs()
        zipColors.clear()
        val made = ArrayList<File>()
        try {
            progress("Membaca arsip…")
            ctx.contentResolver.openInputStream(uri)!!.use { extract(it, tmp, progress) }
            val dbFile = File(tmp, "app.db")
            if (!dbFile.exists()) {
                // bukan .nb-bak Notebloc: ZIP ekspor lama kita (thumbnail/meta.json) atau struktur folder biasa (format baru)
                if (tmp.walkTopDown().any { it.name == "meta.json" && it.parentFile?.name == "thumbnail" })
                    return@withContext importOwn(tmp, progress, made)
                if (tmp.walkTopDown().any { PageNames.isImage(it) })
                    return@withContext importTree(tmp, progress, made)
                error("Bukan file backup yang dikenal (tidak ada app.db, thumbnail/meta.json, maupun gambar)")
            }
            progress("Membaca database…")
            val sq = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY)
            val docRows = ArrayList<DocRow>()
            val pageRows = ArrayList<PageRow>()
            try {
                sq.rawQuery("SELECT * FROM document", null).use { c ->
                    while (c.moveToNext()) docRows.add(
                        DocRow(
                            c.l("i_document_id"), c.s("c_document_title"), c.l("i_date_create"), c.l("i_date_modify"),
                            c.l("i_is_directory") == 1L, c.l("i_directory_id"), c.l("i_date_trash"),
                            c.l("i_directory_color").toInt()
                        )
                    )
                }
                sq.rawQuery("SELECT * FROM page ORDER BY i_document_id, i_page_index", null).use { c ->
                    while (c.moveToNext()) pageRows.add(
                        PageRow(
                            c.l("i_page_id"), c.s("c_storage_path"), c.l("i_date_create"), c.l("i_date_modify"),
                            c.l("i_page_index"), c.l("i_document_id"), c.s("c_original_file_name"),
                            c.l("i_result_image_width").toInt(), c.l("i_result_image_height").toInt(),
                            c.s("c_ocr"), c.noteText(), c.s("c_title"),
                            c.l("i_jpg_quality").toInt().let { if (it <= 0) 80 else it },
                            c.l("i_date_trash"), c.sn("c_markup")
                        )
                    )
                }
            } finally { sq.close() }

            val byId = docRows.associateBy { it.id }
            // item di Sampah jika dirinya atau salah satu folder induknya di Sampah
            fun trashed(r: DocRow): Boolean {
                var cur: DocRow? = r
                var n = 0
                while (cur != null && n++ < 200) {
                    if (cur.trash > 0) return true
                    cur = if (cur.parent == 0L) null else byId[cur.parent]
                }
                return false
            }

            val dirs = docRows.filter { it.isDir }.associateBy { it.id }
            val files = docRows.filter { !it.isDir }
            var skippedTrash = dirs.values.count { trashed(it) } + files.count { trashed(it) }

            val dao = db.dao()
            val folderMap = HashMap<Long, Long>() // id Notebloc -> id kita
            dao.importedFolders().forEach { f -> f.srcId?.let { folderMap[it] = f.id } }
            val existingFolders = folderMap.keys.toSet()
            val docMap = dao.importedDocs().mapNotNull { d -> d.srcId?.let { it to d.id } }.toMap()

            var nFolders = 0; var nDocs = 0; var nPages = 0
            var nNote = 0; var nOcr = 0; var nMarkup = 0
            var missing = 0; var empty = 0; var existing = 0

            val pagesByDoc = pageRows.groupBy { it.docId }

            db.withTransaction {
                // ---- folder (induk dulu) ----
                val visiting = HashSet<Long>()
                suspend fun ensure(id: Long): Long? {
                    folderMap[id]?.let { return it }
                    val r = dirs[id] ?: return null
                    if (trashed(r) || !visiting.add(id)) return null
                    val parentNew = if (r.parent == 0L) null else ensure(r.parent)
                    val newId = dao.insertFolder(
                        FolderEntity(
                            name = r.title.ifBlank { "Folder" }, parentId = parentNew,
                            color = if (r.color == 0) FolderColors[0] else r.color,
                            createdAt = if (r.created > 0) r.created else System.currentTimeMillis(), srcId = r.id
                        )
                    )
                    folderMap[id] = newId
                    nFolders++
                    return newId
                }
                for (d in dirs.values.sortedBy { it.created }) ensure(d.id)
                existing += dirs.values.count { it.id in existingFolders && !trashed(it) }

                // ---- dokumen + halaman ----
                var done = 0
                for (r in files) {
                    done++
                    if (trashed(r)) continue
                    if (r.id in docMap) { existing++; continue }
                    val pages = (pagesByDoc[r.id] ?: emptyList()).filter { it.trash <= 0 }
                    val usable = pages.filter { File(tmp, "${it.storage}/result.jpg").exists() }
                    missing += pages.size - usable.size
                    if (usable.isEmpty()) { empty++; continue }
                    progress("Mengimpor dokumen $done/${files.size}…")

                    val parentNew = if (r.parent == 0L) null else folderMap[r.parent]
                    val docId = dao.insertDoc(
                        DocumentEntity(
                            title = r.title.ifBlank { "Document" }, folderId = parentNew, pageCount = usable.size,
                            sizeBytes = 0, createdAt = if (r.created > 0) r.created else System.currentTimeMillis(),
                            srcId = r.id, modifiedAt = r.modified
                        )
                    )
                    val dir = repo.docDir(docId)
                    dir.mkdirs()
                    made.add(dir)
                    val entities = ArrayList<PageEntity>()
                    usable.forEachIndexed { i, p ->
                        val n = i + 1
                        val src = File(tmp, p.storage)
                        // nama halaman = nama berkas (judul, atau nama asli foto); thumbnail Notebloc tidak dibawa
                        val stem = p.title.ifBlank { p.original.substringAfterLast('/').substringBeforeLast('.') }
                        val placed = repo.placePage(dir, stem, File(src, "result.jpg"), i)
                        if (p.note.isNotBlank()) { val nf = repo.noteFile(docId, placed.name); nf.parentFile?.mkdirs(); nf.writeText(p.note) }
                        val info = File(src, "process.info").takeIf { it.exists() }?.readText()
                        if (p.note.isNotBlank()) nNote++
                        if (p.ocr.isNotBlank()) nOcr++
                        if (!p.markup.isNullOrBlank()) nMarkup++
                        entities.add(
                            PageEntity(
                                docId = docId, idx = n, fileName = placed.name, note = p.note, ocr = p.ocr,
                                markup = p.markup?.takeIf { it.isNotBlank() }, processInfo = info,
                                originalName = p.original, jpgQuality = p.quality, width = p.width, height = p.height,
                                createdAt = p.created, modifiedAt = p.modified, srcId = p.id
                            )
                        )
                    }
                    dao.insertPages(entities)
                    val size = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                    dao.updateDoc(
                        DocumentEntity(
                            docId, r.title.ifBlank { "Document" }, parentNew, usable.size, size,
                            if (r.created > 0) r.created else System.currentTimeMillis(), r.id, r.modified
                        )
                    )
                    nDocs++
                    nPages += usable.size
                }
            }
            made.clear()
            ImportResult(
                nFolders, nDocs, nPages, nNote, nOcr, nMarkup,
                skippedTrash, missing, empty, existing
            )
        } catch (e: Throwable) {
            made.forEach { it.deleteRecursively() }
            throw e
        } finally {
            tmp.deleteRecursively()
        }
    }

    // ---------- format ZIP ekspor kita (lihat BackupExporter) ----------

    private suspend fun importOwn(tmp: File, progress: (String) -> Unit, made: MutableList<File>): ImportResult {
        val dao = db.dao()
        val folderMeta = HashMap<String, JSONObject>()

        // ---- cek integritas SEBELUM menyentuh database ----
        // backup.json ditulis paling akhir oleh ekspor; kalau tidak ada = ekspor terpotong / tidak selesai.
        val bj = File(tmp, "backup.json")
        if (!bj.exists()) error("ZIP tidak lengkap: backup.json tidak ada (ekspor kemungkinan tidak selesai). Ekspor ulang dari perangkat asal.")
        val root = runCatching { JSONObject(bj.readText()) }
            .getOrElse { error("ZIP rusak: backup.json tidak bisa dibaca") }
        root.optJSONArray("folders")?.let { arr ->
            for (i in 0 until arr.length()) arr.getJSONObject(i).let { folderMeta[it.getString("path")] = it }
        }
        var verified = -1
        root.optJSONObject("checksums")?.let { cs -> verified = verifyChecksums(tmp, cs, progress) }
        val rootPath = tmp.canonicalPath
        fun rel(f: File) = f.canonicalPath.removePrefix(rootPath).trimStart(File.separatorChar).replace(File.separatorChar, '/')
        val docDirs = tmp.walkTopDown()
            .filter { it.isDirectory && File(it, "thumbnail/meta.json").exists() }
            .sortedBy { rel(it) }.toList()

        val expectedDocs = root.optJSONObject("counts")?.optInt("docs", -1) ?: -1
        if (expectedDocs >= 0 && expectedDocs != docDirs.size)
            error("ZIP rusak: backup.json mencatat $expectedDocs dokumen, tetapi hanya ${docDirs.size} ditemukan")

        val allFolders = dao.allFolders().toMutableList()
        val allDocs = dao.allDocs()
        val cache = HashMap<String, Long?>()
        var nFolders = 0; var nDocs = 0; var nPages = 0
        var nNote = 0; var nOcr = 0; var nMarkup = 0
        var missing = 0; var empty = 0; var existing = 0

        db.withTransaction {
            suspend fun ensure(path: String): Long? {
                if (path.isEmpty()) return null
                if (cache.containsKey(path)) return cache[path]
                val parent = ensure(path.substringBeforeLast('/', ""))
                val fm = folderMeta[path]
                val name = fm?.optString("name")?.takeIf { it.isNotBlank() } ?: path.substringAfterLast('/').removePrefix("folder_")
                val found = allFolders.firstOrNull { it.parentId == parent && it.name == name }
                val id = if (found != null) found.id else {
                    val color = fm?.optInt("color", FolderColors[0]) ?: FolderColors[0]
                    val created = fm?.optLong("createdAt", 0L)?.takeIf { it > 0 } ?: System.currentTimeMillis()
                    val nid = dao.insertFolder(FolderEntity(name = name, parentId = parent, color = color, createdAt = created))
                    allFolders.add(FolderEntity(nid, name, parent, color, created))
                    nFolders++
                    nid
                }
                cache[path] = id
                return id
            }
            // folder kosong dari backup.json juga dipulihkan
            for (p in folderMeta.keys.sorted()) ensure(p)

            for ((i, dd) in docDirs.withIndex()) {
                progress("Mengimpor dokumen ${i + 1}/${docDirs.size}…")
                val meta = JSONObject(File(dd, "thumbnail/meta.json").readText())
                val folderId = ensure(rel(dd).substringBeforeLast('/', ""))
                val title = meta.optString("title").ifBlank { "Document" }
                val created = meta.optLong("createdAt", 0L).takeIf { it > 0 } ?: System.currentTimeMillis()
                if (allDocs.any { it.folderId == folderId && it.title == title && it.createdAt == created }) { existing++; continue }
                val arr = meta.optJSONArray("pages")
                val pages = (0 until (arr?.length() ?: 0)).map { arr!!.getJSONObject(it) }.sortedBy { it.optInt("index") }
                val usable = pages.filter { File(dd, it.optString("file")).exists() }
                missing += pages.size - usable.size
                if (usable.isEmpty()) { empty++; continue }

                val docId = dao.insertDoc(
                    DocumentEntity(
                        title = title, folderId = folderId, pageCount = usable.size, sizeBytes = 0,
                        createdAt = created, modifiedAt = meta.optLong("modifiedAt", 0L)
                    )
                )
                val dir = repo.docDir(docId)
                dir.mkdirs(); made.add(dir)
                val ents = ArrayList<PageEntity>()
                usable.forEachIndexed { k, p ->
                    val n = k + 1
                    // nama halaman: judul bila ada, kalau tidak nama berkas; thumbnail di backup lama diabaikan
                    val fstem = p.optString("title").ifBlank { p.optString("file").substringBeforeLast('.') }
                    val placed = repo.placePage(dir, fstem, File(dd, p.optString("file")), k)
                    val note = p.optString("note"); val ocr = p.optString("ocr")
                    if (note.isNotBlank()) { val nf = repo.noteFile(docId, placed.name); nf.parentFile?.mkdirs(); nf.writeText(note) }
                    val markup = if (p.isNull("markup")) null else p.optString("markup").takeIf { it.isNotBlank() }
                    if (note.isNotBlank()) nNote++
                    if (ocr.isNotBlank()) nOcr++
                    if (markup != null) nMarkup++
                    ents.add(
                        PageEntity(
                            docId = docId, idx = n, fileName = placed.name, note = note, ocr = ocr, markup = markup,
                            processInfo = if (p.isNull("processInfo")) null else p.optString("processInfo"),
                            originalName = p.optString("originalName"), jpgQuality = p.optInt("quality", 80),
                            width = p.optInt("width"), height = p.optInt("height"),
                            createdAt = p.optLong("createdAt"), modifiedAt = p.optLong("modifiedAt")
                        )
                    )
                }
                dao.insertPages(ents)
                val size = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                dao.updateDoc(
                    DocumentEntity(docId, title, folderId, usable.size, size, created, null, meta.optLong("modifiedAt", 0L))
                )
                nDocs++; nPages += usable.size
            }
        }
        made.clear()
        return ImportResult(nFolders, nDocs, nPages, nNote, nOcr, nMarkup, 0, missing, empty, existing, verified)
    }


    // ---------- format baru: struktur folder biasa (gambar + note/<nama>.txt), lihat BackupExporter ----------

    private suspend fun importTree(tmp: File, progress: (String) -> Unit, made: MutableList<File>): ImportResult {
        val dao = db.dao()
        val rootPath = tmp.canonicalPath
        fun rel(f: File) = f.canonicalPath.removePrefix(rootPath).trimStart(File.separatorChar).replace(File.separatorChar, '/')
        fun imagesIn(d: File) = d.listFiles { f -> PageNames.isImage(f) }?.toList() ?: emptyList()

        // dokumen = folder yang langsung berisi gambar (folder "note" tidak dihitung)
        val allDirs = tmp.walkTopDown().filter { it.isDirectory && it != tmp && it.name != PageNames.NOTE_DIR }.toList()
        val docDirs = allDirs.filter { imagesIn(it).isNotEmpty() }.sortedBy { rel(it) }
        val rootImages = imagesIn(tmp)
        val plainDirs = allDirs.filter { it !in docDirs }.map { rel(it) }.sorted()

        val allFolders = dao.allFolders().toMutableList()
        val allDocs = dao.allDocs()
        val cache = HashMap<String, Long?>()
        var nFolders = 0; var nDocs = 0; var nPages = 0; var nNote = 0
        var empty = 0; var existing = 0

        db.withTransaction {
            suspend fun ensure(path: String): Long? {
                if (path.isEmpty()) return null
                if (cache.containsKey(path)) return cache[path]
                val parent = ensure(path.substringBeforeLast('/', ""))
                val name = path.substringAfterLast('/')
                val found = allFolders.firstOrNull { it.parentId == parent && it.name == name }
                val id = if (found != null) found.id else {
                    val now = System.currentTimeMillis()
                    val color = zipColors[path] ?: FolderColors[0]
                    val nid = dao.insertFolder(FolderEntity(name = name, parentId = parent, color = color, createdAt = now))
                    allFolders.add(FolderEntity(nid, name, parent, color, now))
                    nFolders++
                    nid
                }
                cache[path] = id
                return id
            }
            // folder kosong ikut dipulihkan
            for (p in plainDirs) ensure(p)

            suspend fun importDoc(dd: File, title: String, folderId: Long?, imgs: List<File>, noteDir: File) {
                val sorted = imgs.sortedWith(compareBy<File>({ it.lastModified() / 1000 }, { it.name.lowercase() }))
                // sudah ada (judul sama di folder yang sama dengan nama halaman yang sama) -> lewati
                val dup = allDocs.firstOrNull { it.folderId == folderId && it.title == title }
                if (dup != null) {
                    val have = repo.pageFiles(dup.id).map { it.name.lowercase() }.toSet()
                    if (have == sorted.map { it.name.lowercase() }.toSet()) { existing++; return }
                }
                val now = System.currentTimeMillis()
                val docId = dao.insertDoc(
                    DocumentEntity(title = title, folderId = folderId, pageCount = sorted.size, sizeBytes = 0, createdAt = now, modifiedAt = now)
                )
                val dir = repo.docDir(docId)
                dir.mkdirs(); made.add(dir)
                val ents = ArrayList<PageEntity>()
                sorted.forEachIndexed { k, f ->
                    val noteSrc = File(noteDir, f.nameWithoutExtension + ".txt")
                    val note = if (noteSrc.exists()) noteSrc.readText() else ""
                    val placed = repo.placePage(dir, f.nameWithoutExtension, f, k)
                    if (note.isNotBlank()) { val nf = repo.noteFile(docId, placed.name); nf.parentFile?.mkdirs(); nf.writeText(note); nNote++ }
                    ents.add(PageEntity(docId = docId, idx = k + 1, fileName = placed.name, note = note, createdAt = now, modifiedAt = now))
                }
                dao.insertPages(ents)
                val size = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                dao.updateDoc(DocumentEntity(docId, title, folderId, sorted.size, size, now, null, now))
                nDocs++; nPages += sorted.size
            }

            for ((i, dd) in docDirs.withIndex()) {
                progress("Mengimpor dokumen ${i + 1}/${docDirs.size}…")
                val folderId = ensure(rel(dd).substringBeforeLast('/', ""))
                importDoc(dd, dd.name, folderId, imagesIn(dd), File(dd, PageNames.NOTE_DIR))
            }
            if (rootImages.isNotEmpty()) importDoc(tmp, "Import", null, rootImages, File(tmp, PageNames.NOTE_DIR))
            if (docDirs.isEmpty() && rootImages.isEmpty()) empty++
        }
        made.clear()
        return ImportResult(nFolders, nDocs, nPages, nNote, 0, 0, 0, 0, empty, existing, -2)
    }

    /** Hitung SHA-256 tiap berkas hasil ekstraksi dan cocokkan dengan backup.json. Gagal = ZIP rusak. */
    private fun verifyChecksums(root: File, cs: JSONObject, progress: (String) -> Unit): Int {
        val names = ArrayList<String>()
        val keys = cs.keys()
        while (keys.hasNext()) names.add(keys.next())
        val bad = ArrayList<String>()
        val buf = ByteArray(64 * 1024)
        names.forEachIndexed { i, n ->
            if (i % 10 == 0) progress("Memverifikasi integritas ${i + 1}/${names.size}…")
            val f = target(root, n)
            if (f == null || !f.isFile) { bad.add("hilang: $n"); return@forEachIndexed }
            val md = java.security.MessageDigest.getInstance("SHA-256")
            f.inputStream().use { inp ->
                while (true) {
                    val r = inp.read(buf)
                    if (r < 0) break
                    md.update(buf, 0, r)
                }
            }
            val got = md.digest().joinToString("") { b -> "%02x".format(b) }
            if (!got.equals(cs.optString(n), ignoreCase = true)) bad.add("berubah: $n")
        }
        if (bad.isNotEmpty()) error(
            "ZIP rusak: ${bad.size} dari ${names.size} berkas tidak cocok dengan checksum " +
                "(contoh: ${bad.take(3).joinToString("; ")}). Tidak ada data yang diimpor."
        )
        return names.size
    }

    // ---------- ekstraksi arsip ----------

    private fun extract(raw: InputStream, root: File, progress: (String) -> Unit) {
        val inp = BufferedInputStream(raw, 1 shl 16)
        inp.mark(8)
        val b = ByteArray(4)
        val n = inp.read(b)
        inp.reset()
        val isZip = n == 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte()
        val isGz = n >= 2 && b[0] == 0x1f.toByte() && b[1] == 0x8b.toByte()
        when {
            isZip -> extractZip(inp, root, progress)
            isGz -> extractTar(BufferedInputStream(GZIPInputStream(inp), 1 shl 16), root, progress)
            else -> extractTar(inp, root, progress)
        }
    }

    /** Buang awalan app_data/, tolak path berbahaya. Hasil null = lewati. */
    private fun target(root: File, name0: String): File? {
        var name = name0.replace('\\', '/').trimStart('/')
        while (name.startsWith("./")) name = name.substring(2)
        if (name.startsWith("app_data/")) name = name.removePrefix("app_data/")
        if (name.isEmpty() || name.split('/').any { it == ".." }) return null
        val f = File(root, name)
        val rootPath = root.canonicalPath + File.separator
        return if (f.canonicalPath.startsWith(rootPath)) f else null
    }

    private fun extractZip(inp: InputStream, root: File, progress: (String) -> Unit) {
        val z = ZipInputStream(inp)
        var count = 0
        while (true) {
            val e = z.nextEntry ?: break
            if (e.isDirectory) {
                // folder (termasuk yang kosong) + warnanya
                val d = target(root, e.name) ?: continue
                d.mkdirs()
                FolderColorZip.parse(e.extra)?.let { zipColors[e.name.replace('\\', '/').trim('/')] = it }
                continue
            }
            val f = target(root, e.name) ?: continue
            f.parentFile?.mkdirs()
            f.outputStream().use { z.copyTo(it) }
            if (e.time > 0) f.setLastModified(e.time)
            if (++count % 50 == 0) progress("Membaca arsip… $count berkas")
        }
    }

    private fun extractTar(inp: InputStream, root: File, progress: (String) -> Unit) {
        val h = ByteArray(512)
        var longName: String? = null
        var paxPath: String? = null
        var count = 0
        while (true) {
            if (!readFully(inp, h)) break
            if (h.all { it == 0.toByte() }) break
            var name = cstr(h, 0, 100)
            val ustar = String(h, 257, 5, Charsets.US_ASCII) == "ustar"
            if (ustar) {
                val prefix = cstr(h, 345, 155)
                if (prefix.isNotEmpty()) name = "$prefix/$name"
            }
            val size = octal(h, 124, 12)
            val type = h[156].toInt().toChar()
            val padded = (size + 511) / 512 * 512
            when (type) {
                'L' -> { // nama panjang GNU
                    val d = ByteArray(size.toInt()); readFully(inp, d); skip(inp, padded - size)
                    longName = String(d, Charsets.UTF_8).trimEnd('\u0000', '\n')
                }
                'x' -> { // PAX: ambil "path"
                    val d = ByteArray(size.toInt()); readFully(inp, d); skip(inp, padded - size)
                    paxPath = parsePaxPath(String(d, Charsets.UTF_8))
                }
                '0', '\u0000', '7' -> {
                    val nm = paxPath ?: longName ?: name
                    longName = null; paxPath = null
                    val f = target(root, nm)
                    if (f == null) skip(inp, padded) else {
                        f.parentFile?.mkdirs()
                        f.outputStream().use { o -> copyN(inp, o, size) }
                        skip(inp, padded - size)
                        if (++count % 50 == 0) progress("Membaca arsip… $count berkas")
                    }
                }
                else -> { longName = null; paxPath = null; skip(inp, padded) }
            }
        }
    }

    private fun parsePaxPath(s: String): String? {
        for (line in s.split('\n')) {
            val sp = line.indexOf(' ')
            if (sp < 0) continue
            val kv = line.substring(sp + 1)
            if (kv.startsWith("path=")) return kv.removePrefix("path=")
        }
        return null
    }

    private fun cstr(b: ByteArray, off: Int, len: Int): String {
        var e = off
        while (e < off + len && b[e] != 0.toByte()) e++
        return String(b, off, e - off, Charsets.UTF_8)
    }

    private fun octal(b: ByteArray, off: Int, len: Int): Long {
        if (b[off].toInt() and 0x80 != 0) { // base-256 (berkas sangat besar)
            var v = (b[off].toInt() and 0x7f).toLong()
            for (i in 1 until len) v = (v shl 8) or (b[off + i].toLong() and 0xff)
            return v
        }
        var v = 0L
        for (i in off until off + len) {
            val c = b[i].toInt()
            if (c in 48..55) v = v * 8 + (c - 48)
            else if (c == 0 || (c == 32 && v > 0)) break
        }
        return v
    }

    private fun readFully(inp: InputStream, b: ByteArray): Boolean {
        var o = 0
        while (o < b.size) {
            val n = inp.read(b, o, b.size - o)
            if (n < 0) return o == b.size
            o += n
        }
        return true
    }

    private fun skip(inp: InputStream, n0: Long) {
        var n = n0
        val buf = ByteArray(8192)
        while (n > 0) {
            val s = inp.skip(n)
            if (s > 0) { n -= s; continue }
            val r = inp.read(buf, 0, minOf(buf.size.toLong(), n).toInt())
            if (r < 0) return
            n -= r
        }
    }

    private fun copyN(inp: InputStream, out: java.io.OutputStream, n0: Long) {
        var n = n0
        val buf = ByteArray(1 shl 16)
        while (n > 0) {
            val r = inp.read(buf, 0, minOf(buf.size.toLong(), n).toInt())
            if (r < 0) error("Arsip terpotong / rusak")
            out.write(buf, 0, r)
            n -= r
        }
    }

    private fun moveFile(from: File, to: File) {
        if (to.exists()) to.delete()
        if (!from.renameTo(to)) {
            from.copyTo(to, overwrite = true)
            from.delete()
        }
    }

    private fun Cursor.l(c: String): Long {
        val i = getColumnIndex(c)
        return if (i < 0 || isNull(i)) 0L else getLong(i)
    }

    private fun Cursor.s(c: String): String = sn(c) ?: ""

    /** Semua teks catatan halaman: c_note, ditambah kolom teks lain yang namanya memuat "note"/"memo" (bila ada). Semuanya masuk ke tombol Note. */
    private fun Cursor.noteText(): String {
        val out = ArrayList<String>()
        val main = s("c_note")
        if (main.isNotBlank()) out.add(main)
        for (name in columnNames) {
            val n = name.lowercase()
            if (name == "c_note" || !(n.contains("note") || n.contains("memo"))) continue
            val i = getColumnIndex(name)
            if (i < 0 || isNull(i) || getType(i) != Cursor.FIELD_TYPE_STRING) continue
            val t = getString(i)
            if (!t.isNullOrBlank() && t !in out) out.add(t)
        }
        return out.joinToString("\n\n")
    }

    private fun Cursor.sn(c: String): String? {
        val i = getColumnIndex(c)
        return if (i < 0 || isNull(i)) null else getString(i)
    }
}
