package com.kataklik.notebloc

import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.tasks.await
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Izin Google Drive: drive.file = aplikasi hanya melihat/mengubah berkas yang dibuatnya sendiri. */
object DriveAuth {
    private val scope = Scope("https://www.googleapis.com/auth/drive.file")
    fun request(): AuthorizationRequest = AuthorizationRequest.builder().setRequestedScopes(listOf(scope)).build()

    /** Token akses (diam-diam, setelah izin pernah disetujui). */
    suspend fun token(ctx: Context): String {
        val r = Identity.getAuthorizationClient(ctx).authorize(request()).await()
        if (r.hasResolution()) error("Izin Google Drive perlu disetujui ulang. Tekan tombolnya sekali lagi.")
        return r.accessToken ?: error("Tidak mendapat token Google")
    }
}

/**
 * Sinkron satu arah, dua tombol, ke folder "Notebloc KW Backups" di Google Drive.
 *  - Backup (HP -> Drive): unggah yang baru/berubah; yang SUDAH DIHAPUS di aplikasi dipindah ke folder merah "Dihapus"
 *    (bukan dihapus permanen). Tidak pernah mengunduh / mengubah apa pun di HP.
 *  - Restore (Drive -> HP): unduh ke HP, hanya menambah. Tidak pernah mengunggah / menghapus di Drive.
 * Catatan "apa yang sudah di Drive" ada di tabel sync_entries; "yang sudah dihapus" di sync_tombs.
 */
class DriveSync(private val ctx: Context, private val repo: Repo) {
    private val dao = AppDb.get(ctx).dao()
    private fun api() = DriveApi { _ -> DriveAuth.token(ctx) }

    companion object {
        const val ROOT_NAME = "Notebloc KW Backups"
        const val DELETED_NAME = "Dihapus"
        const val RED = "#cc3a21"
        const val CONFIRM_DELETES_OVER = 50
        private const val PARALLEL = 4
    }

    sealed class Outcome {
        data class Done(val title: String, val text: String) : Outcome()
        data class NeedConfirm(val deletes: Int) : Outcome()
    }

    private fun md5(f: File): String {
        val md = MessageDigest.getInstance("MD5")
        f.inputStream().use { i ->
            val b = ByteArray(64 * 1024)
            while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun isImg(name: String) = name.substringAfterLast('.', "").lowercase() in PageNames.IMAGE_EXT

    private suspend fun ensureRoot(api: DriveApi): String =
        api.findFolder(ROOT_NAME, "root") ?: api.createFolder(ROOT_NAME, "root")

    // =====================================================================================
    //  BACKUP
    // =====================================================================================

    suspend fun backup(confirmedDeletes: Boolean, progress: (String, Int, Int) -> Unit, onFile: (String) -> Unit = {}): Outcome {
        val api = api()
        progress("Menyiapkan folder di Drive…", 0, 0)
        val rootId = ensureRoot(api)

        // HP baru / catatan kosong tetapi Drive sudah berisi: jangan sentuh Drive, minta Restore dulu
        if (dao.syncCount() == 0 && api.children(rootId).any { it.name != DELETED_NAME }) {
            return Outcome.Done(
                "Pakai Restore dulu",
                "Folder \"$ROOT_NAME\" di Drive sudah berisi data, sedangkan HP ini belum pernah disinkronkan. " +
                    "Tekan Restore dulu agar Backup tidak menimpa atau memindahkan isi Drive."
            )
        }

        // ---------- yang sudah dihapus di aplikasi ----------
        val tombs = dao.tombs()
        val effective = tombs.filter { dao.syncEntry(it.syncKey) != null }
        tombs.filter { t -> effective.none { it.syncKey == t.syncKey } }.forEach { dao.delTomb(it.syncKey) }
        if (effective.size > CONFIRM_DELETES_OVER && !confirmedDeletes) return Outcome.NeedConfirm(effective.size)

        var deletedRoot: String? = null
        var dayFolder: String? = null
        val labelFolders = HashMap<String, String>()
        suspend fun deletedFolder(): String =
            deletedRoot ?: (api.findFolder(DELETED_NAME, rootId) ?: api.createFolder(DELETED_NAME, rootId, RED)).also { deletedRoot = it }
        suspend fun today(): String {
            dayFolder?.let { return it }
            val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            val parent = deletedFolder()
            return (api.findFolder(day, parent) ?: api.createFolder(day, parent)).also { dayFolder = it }
        }
        suspend fun labelFolder(label: String): String {
            labelFolders[label]?.let { return it }
            val parent = today()
            return (api.findFolder(label, parent) ?: api.createFolder(label, parent)).also { labelFolders[label] = it }
        }

        var moved = 0
        val ordered = effective.sortedBy {
            when { it.syncKey.startsWith("d:") -> 0; it.syncKey.startsWith("f:") -> 2; else -> 1 }
        }
        for ((i, t) in ordered.withIndex()) {
            progress("Memindahkan yang dihapus ke folder Dihapus…", i, ordered.size)
            val e = dao.syncEntry(t.syncKey) ?: continue
            val k = t.syncKey
            val target = if (k.startsWith("p:") || k.startsWith("n:")) labelFolder(t.label.ifBlank { "Tanpa judul" }) else today()
            try { api.move(e.driveId, null, target, e.parentDriveId, null) } catch (_: DriveNotFound) {}
            if (k.startsWith("d:")) {
                val id = k.removePrefix("d:")
                dao.delSyncEntry("d:$id"); dao.delSyncEntry("nd:$id")
                dao.delSyncEntriesPrefix("p:$id/"); dao.delSyncEntriesPrefix("n:$id/")
            } else dao.delSyncEntry(k)
            dao.delTomb(k)
            moved++
        }

        // ---------- folder & dokumen (struktur) ----------
        progress("Memeriksa struktur folder…", 0, 0)
        val folders = dao.allFolders()
        val docs = dao.allDocs()
        val fById = folders.associateBy { it.id }

        val colorPrefs = ctx.getSharedPreferences("drive_colors", android.content.Context.MODE_PRIVATE)
        suspend fun syncFolder(key: String, name: String, parentDrive: String, color: Int? = null): String {
            val e = dao.syncEntry(key)
            if (e != null) {
                if (e.name != name || e.parentDriveId != parentDrive) {
                    try {
                        api.move(
                            e.driveId, name.takeIf { it != e.name },
                            parentDrive.takeIf { it != e.parentDriveId }, e.parentDriveId.takeIf { it != parentDrive }, null
                        )
                        dao.putSyncEntry(e.copy(name = name, parentDriveId = parentDrive))
                    } catch (_: DriveNotFound) {
                        // folder di Drive hilang (dihapus manual): buat ulang, isinya diunggah ulang
                        if (key.startsWith("d:")) {
                            val id = key.removePrefix("d:")
                            dao.delSyncEntry("nd:$id"); dao.delSyncEntriesPrefix("p:$id/"); dao.delSyncEntriesPrefix("n:$id/")
                        }
                        val nid = api.createFolder(name, parentDrive, nbColor = color)
                        dao.putSyncEntry(SyncEntry(key, nid, parentDrive, name))
                        if (color != null) colorPrefs.edit().putInt(key, color).apply()
                        return nid
                    }
                }
                // warna folder berubah (atau belum pernah dikirim): perbarui di Drive
                if (color != null && !(colorPrefs.contains(key) && colorPrefs.getInt(key, 0) == color)) {
                    try { api.setFolderColor(e.driveId, color); colorPrefs.edit().putInt(key, color).apply() } catch (_: DriveNotFound) {}
                }
                return e.driveId
            }
            val id = api.createFolder(name, parentDrive, nbColor = color)
            dao.putSyncEntry(SyncEntry(key, id, parentDrive, name))
            if (color != null) colorPrefs.edit().putInt(key, color).apply()
            return id
        }

        val folderDrive = HashMap<Long, String>()
        suspend fun folderOf(f: FolderEntity, depth: Int = 0): String {
            folderDrive[f.id]?.let { return it }
            val parent = f.parentId?.let { fById[it] }
            val parentDrive = if (parent != null && depth < 100) folderOf(parent, depth + 1) else rootId
            return syncFolder("f:${f.id}", f.name.ifBlank { "Tanpa nama" }, parentDrive, f.color).also { folderDrive[f.id] = it }
        }
        folders.forEach { folderOf(it) }

        // ---------- berkas: kumpulkan yang perlu diunggah (hanya bandingkan ukuran + waktu-ubah, tanpa membaca isi) ----------
        class Task(val key: String, val file: File, val parent: String)
        val entries = dao.syncEntries().associateBy { it.syncKey }
        val tasks = ArrayList<Task>()
        for (d in docs) {
            val parentDrive = d.folderId?.let { fById[it] }?.let { folderOf(it) } ?: rootId
            val dd = syncFolder("d:${d.id}", d.title.ifBlank { "Tanpa judul" }, parentDrive)
            var noteDir: String? = null
            for (f in repo.pageFiles(d.id)) {
                val pk = "p:${d.id}/${f.name}"
                val pe = entries[pk]
                if (pe == null || pe.size != f.length() || pe.mtime != f.lastModified() || pe.parentDriveId != dd) tasks.add(Task(pk, f, dd))
                val nf = repo.noteFile(d.id, f.name)
                if (nf.exists() && nf.length() > 0) {
                    val nk = "n:${d.id}/${f.name}"
                    val ne = entries[nk]
                    val nd = noteDir ?: syncFolder("nd:${d.id}", PageNames.NOTE_DIR, dd).also { noteDir = it }
                    if (ne == null || ne.size != nf.length() || ne.mtime != nf.lastModified() || ne.parentDriveId != nd) tasks.add(Task(nk, nf, nd))
                }
            }
        }

        val uploaded = AtomicInteger(); val updated = AtomicInteger(); val orderOnly = AtomicInteger()
        val failed = AtomicInteger(); val done = AtomicInteger(); val firstError = AtomicReference<String?>(null)
        val sem = Semaphore(PARALLEL)
        coroutineScope {
            tasks.map { t ->
                async {
                    sem.withPermit {
                        if (failed.get() >= 10 && uploaded.get() + updated.get() == 0) {
                            throw IllegalStateException(firstError.get() ?: "Terlalu banyak yang gagal")
                        }
                        try {
                            val f = t.file
                            if (f.exists()) {
                                val len = f.length(); val lm = f.lastModified()
                                val e = entries[t.key]
                                if (e != null) {
                                    val sum = md5(f)
                                    if (sum == e.md5 && len == e.size) {
                                        // isi sama, hanya waktu-ubah (urutan) / induk berubah
                                        api.move(e.driveId, null, t.parent.takeIf { it != e.parentDriveId }, e.parentDriveId.takeIf { it != t.parent }, lm)
                                        dao.putSyncEntry(e.copy(parentDriveId = t.parent, mtime = lm))
                                        orderOnly.incrementAndGet()
                                    } else {
                                        onFile("↑ " + f.name)
                                        val r = try { api.upload(t.parent, f.name, f, lm, e.driveId) }
                                        catch (_: DriveNotFound) { api.upload(t.parent, f.name, f, lm, null) }
                                        dao.putSyncEntry(SyncEntry(t.key, r.id, t.parent, f.name, len, lm, r.md5.ifEmpty { sum }))
                                        updated.incrementAndGet()
                                    }
                                } else {
                                    onFile("↑ " + f.name)
                                    val r = api.upload(t.parent, f.name, f, lm, null)
                                    dao.putSyncEntry(SyncEntry(t.key, r.id, t.parent, f.name, len, lm, r.md5))
                                    uploaded.incrementAndGet()
                                }
                            }
                        } catch (e: DriveAuthExpired) { throw e }
                        catch (e: CancellationException) { throw e }
                        catch (e: IllegalStateException) { throw e }
                        catch (e: Exception) {
                            failed.incrementAndGet(); firstError.compareAndSet(null, e.message ?: e.javaClass.simpleName)
                        }
                        progress("Mengunggah ${done.incrementAndGet()}/${tasks.size}…", done.get(), tasks.size)
                    }
                }
            }.awaitAll()
        }

        val sb = StringBuilder("Backup ke \"$ROOT_NAME\" selesai:\n")
        sb.append("• ${uploaded.get()} berkas baru diunggah\n• ${updated.get()} berkas diperbarui\n")
        if (orderOnly.get() > 0) sb.append("• ${orderOnly.get()} hanya urutan/lokasi diperbarui\n")
        if (moved > 0) sb.append("• $moved item yang kamu hapus dipindah ke folder Dihapus\n")
        if (tasks.isEmpty() && moved == 0) sb.append("• Tidak ada perubahan, semuanya sudah ada di Drive\n")
        if (failed.get() > 0) sb.append("• ${failed.get()} gagal (${firstError.get()}). Tekan Backup lagi untuk mencoba ulang.\n")
        return Outcome.Done(if (failed.get() > 0) "Backup selesai sebagian" else "Backup selesai", sb.toString().trim())
    }

    // =====================================================================================
    //  RESTORE
    // =====================================================================================

    suspend fun restore(progress: (String, Int, Int) -> Unit, onFile: (String) -> Unit = {}): Outcome {
        val api = api()
        progress("Mencari folder backup di Drive…", 0, 0)
        val rootId = api.findFolder(ROOT_NAME, "root") ?: return Outcome.Done(
            "Tidak ada backup",
            "Folder \"$ROOT_NAME\" belum ada di Drive. Jalankan Backup dulu dari HP yang berisi data."
        )
        progress("Membaca daftar berkas di Drive…", 0, 0)
        val all = api.listAll()
        val byParent = all.groupBy { it.parentId }
        fun kids(id: String) = byParent[id].orEmpty()
        val deletedId = kids(rootId).firstOrNull { it.isFolder && it.name == DELETED_NAME }?.id

        // total gambar (tanpa isi folder Dihapus), untuk progres
        var total = 0
        fun count(id: String) { for (k in kids(id)) { if (k.isFolder) count(k.id) else if (isImg(k.name)) total++ } }
        for (c in kids(rootId)) if (c.isFolder && c.id != deletedId) count(c.id)

        val activeFolders = dao.allFolders().toMutableList()
        val activeDocs = dao.allDocs().toMutableList()
        val entries = dao.syncEntries()
        val tmpDir = File(ctx.cacheDir, "restore").apply { deleteRecursively(); mkdirs() }
        val tmp = File(tmpDir, "dl.tmp")
        var nFolders = 0; var nDocs = 0; var nPages = 0; var nNotes = 0
        var same = 0; var conflicts = 0; var noteConflicts = 0; var seen = 0

        suspend fun ensureLocalFolder(node: RemoteFile, parentLocal: Long?): Long {
            val linked = entries.firstOrNull { it.syncKey.startsWith("f:") && it.driveId == node.id }
                ?.syncKey?.removePrefix("f:")?.toLongOrNull()
            val found = activeFolders.firstOrNull { it.id == linked }
                ?: activeFolders.firstOrNull { it.parentId == parentLocal && it.name == node.name }
            if (found != null && node.color != null && found.color != node.color) {
                // warna folder di Drive berbeda: ikuti Drive
                val upd = found.copy(color = node.color)
                dao.updateFolder(upd)
                val ix = activeFolders.indexOfFirst { it.id == found.id }
                if (ix >= 0) activeFolders[ix] = upd
            }
            val id = if (found != null) found.id else {
                val now = System.currentTimeMillis()
                val color = node.color ?: FolderColors[0]
                val nid = dao.insertFolder(FolderEntity(name = node.name, parentId = parentLocal, color = color, createdAt = now))
                activeFolders.add(FolderEntity(nid, node.name, parentLocal, color, now))
                nFolders++
                nid
            }
            dao.putSyncEntry(SyncEntry("f:$id", node.id, node.parentId.orEmpty(), node.name))
            return id
        }

        suspend fun setNoteRow(docId: Long, fileName: String, text: String) {
            val row = dao.pagesOf(docId).firstOrNull { it.fileName == fileName }
            val now = System.currentTimeMillis()
            if (row != null) dao.updatePages(listOf(row.copy(note = text, modifiedAt = now)))
            else dao.insertPages(listOf(PageEntity(docId = docId, idx = 0, note = text, fileName = fileName, createdAt = now, modifiedAt = now)))
        }

        suspend fun restoreDoc(node: RemoteFile, localFolder: Long?) {
            val linked = entries.firstOrNull { it.syncKey.startsWith("d:") && it.driveId == node.id }
                ?.syncKey?.removePrefix("d:")?.toLongOrNull()
            var doc = activeDocs.firstOrNull { it.id == linked }
                ?: activeDocs.firstOrNull { it.folderId == localFolder && it.title == node.name }
            val isNew = doc == null
            if (doc == null) {
                val now = System.currentTimeMillis()
                val id = dao.insertDoc(DocumentEntity(title = node.name, folderId = localFolder, pageCount = 0, sizeBytes = 0, createdAt = now, modifiedAt = now))
                doc = DocumentEntity(id, node.name, localFolder, 0, 0, now, null, now)
                activeDocs.add(doc)
                nDocs++
            }
            val docId = doc.id
            val dir = repo.docDir(docId).apply { mkdirs() }
            dao.putSyncEntry(SyncEntry("d:$docId", node.id, node.parentId.orEmpty(), node.name))
            val ks = kids(node.id)
            val images = ks.filter { !it.isFolder && isImg(it.name) }
                .sortedWith(compareBy<RemoteFile>({ it.mtime / 1000 }, { it.name.lowercase() }))
            val noteFolder = ks.firstOrNull { it.isFolder && it.name == PageNames.NOTE_DIR }
            if (noteFolder != null) dao.putSyncEntry(SyncEntry("nd:$docId", noteFolder.id, node.id, PageNames.NOTE_DIR))

            val localByName = repo.pageFiles(docId).associateBy { it.name.lowercase() }.toMutableMap()
            var appendPos = localByName.size
            val byStem = HashMap<String, File>()
            val newRows = ArrayList<PageEntity>()
            fun link(f: File, r: RemoteFile) = PageLink(SyncEntry("p:$docId/${f.name}", r.id, node.id, f.name, f.length(), f.lastModified(), r.md5))
            val links = ArrayList<PageLink>()

            for ((k, r) in images.withIndex()) {
                val nth = ++seen
                progress("Mengunduh $nth/$total…", nth - 1, total)
                val lf = localByName[r.name.lowercase()]
                if (lf != null && md5(lf) == r.md5) {
                    links.add(link(lf, r)); byStem[lf.nameWithoutExtension.lowercase()] = lf; same++
                    continue
                }
                onFile("↓ " + r.name)
                api.download(r.id, tmp)
                val stem = r.name.substringBeforeLast('.')
                if (lf != null) {
                    // nama sama, isi beda: simpan salinan Drive sebagai "nama (2)", berkas HP tidak diganggu
                    val placed = repo.placePage(dir, stem, tmp, appendPos++)
                    newRows.add(PageEntity(docId = docId, idx = 0, fileName = placed.name, createdAt = System.currentTimeMillis(), modifiedAt = System.currentTimeMillis()))
                    conflicts++; nPages++
                } else {
                    val placed = repo.placePage(dir, stem, tmp, if (isNew) k else appendPos++)
                    if (isNew && r.mtime > 0) placed.setLastModified(r.mtime)   // waktu-ubah di Drive = urutan halaman
                    links.add(link(placed, r)); byStem[placed.nameWithoutExtension.lowercase()] = placed
                    newRows.add(PageEntity(docId = docId, idx = 0, fileName = placed.name, createdAt = System.currentTimeMillis(), modifiedAt = System.currentTimeMillis()))
                    nPages++
                }
            }
            if (newRows.isNotEmpty()) dao.insertPages(newRows)
            links.forEach { dao.putSyncEntry(it.entry) }
            localByName.values.forEach { byStem.putIfAbsent(it.nameWithoutExtension.lowercase(), it) }

            if (noteFolder != null) for (nr in kids(noteFolder.id)) {
                if (nr.isFolder || !nr.name.endsWith(".txt", true)) continue
                val page = byStem[nr.name.substringBeforeLast('.').lowercase()] ?: continue
                val nf = repo.noteFile(docId, page.name)
                val nk = "n:$docId/${page.name}"
                if (nf.exists() && nf.length() > 0) {
                    if (md5(nf) == nr.md5) dao.putSyncEntry(SyncEntry(nk, nr.id, noteFolder.id, nf.name, nf.length(), nf.lastModified(), nr.md5))
                    else noteConflicts++
                } else {
                    onFile("↓ " + nr.name)
                    api.download(nr.id, tmp)
                    val text = tmp.readText()
                    nf.parentFile?.mkdirs(); nf.writeText(text)
                    setNoteRow(docId, page.name, text)
                    dao.putSyncEntry(SyncEntry(nk, nr.id, noteFolder.id, nf.name, nf.length(), nf.lastModified(), nr.md5))
                    nNotes++
                }
            }
            repo.refreshDoc(doc)
        }

        suspend fun visit(node: RemoteFile, localParent: Long?) {
            val ks = kids(node.id)
            if (ks.any { !it.isFolder && isImg(it.name) }) restoreDoc(node, localParent)
            else {
                val lf = ensureLocalFolder(node, localParent)
                for (c in ks) if (c.isFolder && c.name != PageNames.NOTE_DIR) visit(c, lf)
            }
        }
        try {
            for (c in kids(rootId)) if (c.isFolder && c.id != deletedId) visit(c, null)
        } finally { tmpDir.deleteRecursively() }

        val sb = StringBuilder("Restore dari \"$ROOT_NAME\" selesai:\n")
        sb.append("• $nFolders folder, $nDocs dokumen baru, $nPages halaman, $nNotes catatan ditambahkan\n")
        if (same > 0) sb.append("• $same halaman sudah sama, dilewati\n")
        if (conflicts > 0) sb.append("• $conflicts halaman bentrok nama: salinan Drive disimpan sebagai \"nama (2)\"\n")
        if (noteConflicts > 0) sb.append("• $noteConflicts catatan berbeda: catatan di HP dipertahankan\n")
        if (nPages + nNotes + nFolders + nDocs == 0 && conflicts == 0) sb.append("• Tidak ada yang perlu ditambahkan\n")
        sb.append("Isi folder Dihapus tidak ikut dipulihkan.")
        return Outcome.Done("Restore selesai", sb.toString())
    }

    private class PageLink(val entry: SyncEntry)

    // =====================================================================================
    //  Kosongkan folder Dihapus (permanen)
    // =====================================================================================

    suspend fun emptyDeleted(): Outcome {
        val api = api()
        val root = api.findFolder(ROOT_NAME, "root")
            ?: return Outcome.Done("Tidak ada folder", "Folder \"$ROOT_NAME\" belum ada di Drive.")
        val del = api.findFolder(DELETED_NAME, root)
            ?: return Outcome.Done("Sudah kosong", "Belum ada yang dipindah ke folder Dihapus.")
        val items = api.children(del)
        items.forEach { api.delete(it.id) }
        return Outcome.Done("Selesai", "${items.size} grup (per tanggal) dihapus permanen dari folder Dihapus di Drive.")
    }
}
