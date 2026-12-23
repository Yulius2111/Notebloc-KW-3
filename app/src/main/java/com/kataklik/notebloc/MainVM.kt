package com.kataklik.notebloc

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.File

/** Rename manager terbuka: docId null = semua dokumen, selain itu hanya dokumen tersebut. */
class RenameScope(val docId: Long?)

enum class SortBy { NAME, DATE, MANUAL }

/** Kemajuan ekspor: [frac] 0..1 dan perkiraan sisa waktu [eta] (teks). */
data class ExportProg(val frac: Float, val eta: String)

data class FolderItem(val f: FolderEntity, val docCount: Int, val size: Long)

data class UiState(
    val folderId: Long? = null,
    val path: List<FolderEntity> = emptyList(),
    val folders: List<FolderItem> = emptyList(),
    val docs: List<DocumentEntity> = emptyList(),
    val total: Int = 0,
    val allFolders: List<FolderEntity> = emptyList(),
    val allDocs: List<DocumentEntity> = emptyList()
)

/** Keadaan dialog sinkron Google Drive. */
sealed class DriveUi {
    /** [files]: nama berkas yang baru diproses (terbaru di atas); [etaSec]: perkiraan sisa detik, -1 = belum bisa dihitung. */
    data class Working(
        val text: String, val done: Int = 0, val total: Int = 0,
        val files: List<String> = emptyList(), val etaSec: Long = -1
    ) : DriveUi()
    data class Result(val title: String, val text: String) : DriveUi()
    data class ConfirmDeletes(val count: Int) : DriveUi()
    object ConfirmEmpty : DriveUi()
}

enum class DriveAction { BACKUP, RESTORE, EMPTY }

/** ADMIN: boleh Backup / Restore / Kosongkan folder Dihapus. CLIENT: hanya Restore (Drive -> HP). */
enum class DriveRole { ADMIN, CLIENT }

class MainVM(private val app: Application) : AndroidViewModel(app) {
    val repo = Repo(app)
    val scan = ScanSession(app, viewModelScope)
    var pendingCamera: File? = null
    val currentId = MutableStateFlow<Long?>(null)
    val query = MutableStateFlow("")
    private val prefs = app.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)
    val sort = MutableStateFlow(
        runCatching { SortBy.valueOf(prefs.getString("sort", null) ?: "DATE") }.getOrDefault(SortBy.DATE)
    )
    val glass = MutableStateFlow(
        runCatching { GlassPreset.valueOf(prefs.getString("glass", null) ?: "SOLID") }.getOrDefault(GlassPreset.SOLID)
    )
    fun setGlass(p: GlassPreset) { glass.value = p; prefs.edit().putString("glass", p.name).apply() }
    fun setSort(s: SortBy) { sort.value = s; prefs.edit().putString("sort", s.name).apply() }
    val grid = MutableStateFlow(false)
    val openDocId = MutableStateFlow<Long?>(null)
    /** Halaman yang sedang dilihat di viewer (mulai 0); null = tampilkan grid halaman dokumen. */
    val openPage = MutableStateFlow<Int?>(null)
    /** Dokumen yang sedang dipilihkan thumbnail-nya (mode "Ganti thumbnail"); null = tidak aktif. */
    val coverPickId = MutableStateFlow<Long?>(null)
    val busy = MutableStateFlow(false)
    val busyText = MutableStateFlow("")
    val importReport = MutableStateFlow<String?>(null)
    val exportProgress = MutableStateFlow<ExportProg?>(null)
    val showTrash = MutableStateFlow(false)
    val renameScope = MutableStateFlow<RenameScope?>(null)
    /** Kamera dalam aplikasi sedang terbuka. */
    val cameraOpen = MutableStateFlow(false)

    // ---------- mode pilih (tahan item): kunci "f<id>" folder, "d<id>" dokumen ----------
    val selected = MutableStateFlow<Set<String>>(emptySet())
    /** Ekspor sebagian yang menunggu pemilihan berkas tujuan; null = ekspor semua. */
    var pendingExport: ExportSelection? = null
    /** Pesan jika ekspor terakhir terhenti (aplikasi tertutup paksa / mati); ditutup dengan tombol ✕. */
    val exportAlert = MutableStateFlow<String?>(null)

    val noteDocIds: StateFlow<Set<Long>> =
        repo.noteDocs.map { it.toSet() }.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    val trashFolders: StateFlow<List<FolderEntity>> =
        repo.trashedFolders.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val trashDocs: StateFlow<List<DocumentEntity>> =
        repo.trashedDocs.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // ---------- sinkron Google Drive (dua tombol: Backup HP -> Drive, Restore Drive -> HP) ----------
    val driveUi = MutableStateFlow<DriveUi?>(null)
    private var driveJob: kotlinx.coroutines.Job? = null

    /** Dipanggil setelah izin Google Drive disetujui (atau sudah pernah disetujui). */
    fun driveStart(a: DriveAction, confirmed: Boolean = false) {
        if (driveJob?.isActive == true) return
        if (driveRole.value == DriveRole.CLIENT && a != DriveAction.RESTORE) {
            driveUi.value = DriveUi.Result("Perangkat Client", "Perangkat ini diset sebagai Client, jadi hanya bisa Restore. Ubah peran ke Admin di menu Backup management bila ingin Backup.")
            return
        }
        if (a == DriveAction.EMPTY && !confirmed) { driveUi.value = DriveUi.ConfirmEmpty; return }
        driveUi.value = DriveUi.Working("Menghubungkan ke Google Drive…")
        synchronized(recentFiles) { recentFiles.clear() }
        workStartMs = 0L
        val sync = DriveSync(app, repo)
        driveJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val prog: (String, Int, Int) -> Unit = { t, d, n ->
                    driveUi.update { cur ->
                        val files = (cur as? DriveUi.Working)?.files ?: emptyList()
                        DriveUi.Working(t, d, n, files, etaSeconds(d, n))
                    }
                }
                val onFile: (String) -> Unit = { name ->
                    if (workStartMs == 0L) workStartMs = System.currentTimeMillis()
                    val list = synchronized(recentFiles) {
                        recentFiles.addFirst(name)
                        while (recentFiles.size > RECENT_MAX) recentFiles.removeLast()
                        recentFiles.toList()
                    }
                    driveUi.update { cur -> if (cur is DriveUi.Working) cur.copy(files = list) else cur }
                }
                val out = when (a) {
                    DriveAction.BACKUP -> sync.backup(confirmed, prog, onFile)
                    DriveAction.RESTORE -> sync.restore(prog, onFile)
                    DriveAction.EMPTY -> sync.emptyDeleted()
                }
                driveUi.value = when (out) {
                    is DriveSync.Outcome.Done -> DriveUi.Result(out.title, out.text)
                    is DriveSync.Outcome.NeedConfirm -> DriveUi.ConfirmDeletes(out.deletes)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = when (e) {
                    is java.net.UnknownHostException, is java.net.SocketTimeoutException -> "Tidak ada koneksi internet. Yang sudah terunggah tetap tersimpan; tekan lagi untuk melanjutkan."
                    else -> e.message ?: e.javaClass.simpleName
                }
                driveUi.value = DriveUi.Result("Gagal", msg)
            }
        }
    }

    fun driveCancel() { driveJob?.cancel(); driveUi.value = null }

    // ---------- peran perangkat: Admin (Backup + Restore + Kosongkan) atau Client (hanya Restore) ----------
    val driveRole = MutableStateFlow(
        runCatching { DriveRole.valueOf(prefs.getString("drive_role", null) ?: "ADMIN") }.getOrDefault(DriveRole.ADMIN)
    ).also { AppTheme.gray = it.value == DriveRole.CLIENT }
    fun setDriveRole(r: DriveRole) { driveRole.value = r; AppTheme.gray = r == DriveRole.CLIENT; prefs.edit().putString("drive_role", r.name).apply() }

    // ---------- progres live: nama berkas terakhir + perkiraan waktu selesai ----------
    private val recentFiles = java.util.ArrayDeque<String>()
    @Volatile private var workStartMs = 0L
    private val RECENT_MAX = 8

    /** Perkiraan sisa detik dari laju berkas yang sudah selesai; -1 bila belum cukup data. */
    private fun etaSeconds(done: Int, total: Int): Long {
        val st = workStartMs
        if (st == 0L || total <= 0 || done <= 0 || done >= total) return -1
        val elapsed = System.currentTimeMillis() - st
        if (elapsed < 1500) return -1
        return elapsed * (total - done) / done / 1000
    }

    /** true selama berkas lama dirapikan ke tata letak baru (sekali saja, saat pertama membuka versi ini). */
    val migrating = MutableStateFlow(true)

    init {
        viewModelScope.launch {
            runCatching { repo.migrateLayout() }
            migrating.value = false
        }
        // Hapus permanen isi Tempat sampah yang sudah lewat 30 hari
        viewModelScope.launch { runCatching { repo.purgeExpired() } }
        // Ekspor sebelumnya terhenti di tengah jalan? Beri tahu.
        ExportGuard.takeInterrupted(app)?.let { msg ->
            exportAlert.value = msg
            ExportGuard.notify(app, msg)
        }
    }

    val state: StateFlow<UiState> =
        combine(repo.folders, repo.docs, currentId, query, sort) { fs, ds, cur, q, so -> build(fs, ds, cur, q, so) }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.Eagerly, UiState())

    private fun build(fs: List<FolderEntity>, ds: List<DocumentEntity>, cur: Long?, q0: String, so: SortBy): UiState {
        val docsBy = ds.groupBy { it.folderId }
        fun stat(f: FolderEntity): FolderItem {
            val ids = listOf(f.id) + descendantIds(fs, f.id)
            val l = ids.flatMap { docsBy[it].orEmpty() }
            return FolderItem(f, l.size, l.sumOf { it.sizeBytes })
        }
        val q = q0.trim().lowercase()
        var fl = if (q.isEmpty()) fs.filter { it.parentId == cur } else fs.filter { it.name.lowercase().contains(q) }
        var dl = if (q.isEmpty()) ds.filter { it.folderId == cur } else ds.filter { it.title.lowercase().contains(q) }
        when (so) {
            SortBy.NAME -> {
                fl = fl.sortedBy { it.name.lowercase() }
                dl = dl.sortedBy { it.title.lowercase() }
            }
            SortBy.MANUAL -> {
                fl = fl.sortedWith(compareBy<FolderEntity> { it.sortPos }.thenByDescending { it.createdAt })
                dl = dl.sortedWith(compareBy<DocumentEntity> { it.sortPos }.thenByDescending { it.createdAt })
            }
            SortBy.DATE -> {
                fl = fl.sortedByDescending { it.createdAt }
                dl = dl.sortedByDescending { it.createdAt }
            }
        }
        val path = generateSequence(fs.find { it.id == cur }) { p -> fs.find { it.id == p.parentId } }.toList().reversed()
        return UiState(cur, path, fl.map { stat(it) }, dl, ds.size, fs, ds)
    }

    fun open(id: Long?) { currentId.value = id; query.value = ""; selected.value = emptySet() }

    fun toggleSel(key: String) { selected.value = selected.value.let { if (key in it) it - key else it + key } }
    fun clearSel() { selected.value = emptySet() }
    fun selectAllVisible() {
        val st = state.value
        selected.value = st.folders.map { "f${it.f.id}" }.toSet() + st.docs.map { "d${it.id}" }.toSet()
    }

    private fun selIds(): Pair<List<Long>, List<Long>> {
        val s = selected.value
        return s.filter { it.startsWith("f") }.map { it.drop(1).toLong() } to
            s.filter { it.startsWith("d") }.map { it.drop(1).toLong() }
    }

    /** Folder terpilih yang bukan bagian dari folder terpilih lain, plus himpunan seluruh subtree-nya. */
    private fun topFolders(fids: List<Long>, all: List<FolderEntity>): Pair<List<Long>, Set<Long>> {
        val inner = fids.flatMap { descendantIds(all, it) }.toSet()
        val sub = fids.flatMap { listOf(it) + descendantIds(all, it) }.toSet()
        return fids.filter { it !in inner } to sub
    }

    /** Semua dokumen yang tercakup pilihan (dokumen langsung + isi folder terpilih). */
    fun selectedDocs(): List<DocumentEntity> {
        val st = state.value
        val (fids, dids) = selIds()
        val (_, sub) = topFolders(fids, st.allFolders)
        return st.allDocs.filter { it.id in dids || it.folderId in sub }
    }

    fun selectedExport(): ExportSelection {
        val (fids, dids) = selIds()
        return ExportSelection(fids.toSet(), dids.toSet())
    }

    /** Pilihan hanya satu item? (untuk menu Ganti nama) */
    fun singleSelected(): Any? {
        val st = state.value
        val s = selected.value
        if (s.size != 1) return null
        val k = s.first()
        val id = k.drop(1).toLongOrNull() ?: return null
        return if (k.startsWith("f")) st.allFolders.find { it.id == id } else st.allDocs.find { it.id == id }
    }

    fun deleteSelected() {
        val st = state.value
        val (fids, dids) = selIds()
        val (top, sub) = topFolders(fids, st.allFolders)
        val docs = st.allDocs.filter { it.id in dids && it.folderId !in sub }
        if (currentId.value in sub) currentId.value = null
        clearSel()
        viewModelScope.launch {
            top.forEach { repo.deleteFolder(it) }
            docs.forEach { repo.deleteDoc(it) }
        }
    }

    fun moveSelected(target: Long?) {
        val st = state.value
        val (fids, dids) = selIds()
        val (top, sub) = topFolders(fids, st.allFolders)
        val folders = st.allFolders.filter { it.id in top }
        val docs = st.allDocs.filter { it.id in dids && it.folderId !in sub }
        clearSel()
        viewModelScope.launch {
            folders.forEach { repo.updateFolder(it.copy(parentId = target)) }
            docs.forEach { repo.updateDoc(it.copy(folderId = target)) }
        }
    }
    fun up() { currentId.value = state.value.path.dropLast(1).lastOrNull()?.id; selected.value = emptySet() }

    fun createFolder(name: String, color: Int) = viewModelScope.launch { repo.createFolder(name, currentId.value, color) }
    fun renameFolder(f: FolderEntity, name: String) = viewModelScope.launch { repo.updateFolder(f.copy(name = name)) }
    fun recolorFolder(f: FolderEntity, color: Int) = viewModelScope.launch { repo.updateFolder(f.copy(color = color)) }
    fun moveFolder(f: FolderEntity, target: Long?) = viewModelScope.launch { repo.updateFolder(f.copy(parentId = target)) }
    fun renameDoc(d: DocumentEntity, title: String) = viewModelScope.launch { repo.updateDoc(d.copy(title = title)) }
    fun moveDoc(d: DocumentEntity, target: Long?) = viewModelScope.launch { repo.updateDoc(d.copy(folderId = target)) }

    fun deleteFolder(f: FolderEntity) {
        val all = state.value.allFolders
        if (currentId.value in (listOf(f.id) + descendantIds(all, f.id))) currentId.value = f.parentId
        viewModelScope.launch { repo.deleteFolder(f.id) }
    }

    fun deleteDoc(d: DocumentEntity) = viewModelScope.launch { repo.deleteDoc(d) }

    /** Urutan manual hasil seret-lepas di daftar: berlaku untuk folder & dokumen di tingkat yang sedang dibuka. */
    fun saveOrder(folderIds: List<Long>, docIds: List<Long>) {
        setSort(SortBy.MANUAL)
        viewModelScope.launch { repo.saveOrder(folderIds, docIds) }
    }
    fun reorderPages(d: DocumentEntity, order: List<Int>) { viewModelScope.launch { repo.reorderPages(d, order) } }

    /** Nama berkas ekspor: backup global = backup_TANGGAL_JAM-MENIT; sebagian = NamaItem[_+N]_TANGGAL_JAM-MENIT. */
    fun exportFileName(): String {
        val stamp = java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm", java.util.Locale.US).format(java.util.Date())
        val sel = pendingExport ?: return "backup_$stamp.zip"
        val st = state.value
        val names = sel.folderIds.mapNotNull { id -> st.allFolders.find { it.id == id }?.name } +
            sel.docIds.mapNotNull { id -> st.allDocs.find { it.id == id }?.title }
        val base = names.firstOrNull()?.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_")?.trim()?.take(60)
            ?.takeIf { it.isNotBlank() } ?: "backup"
        val extra = if (names.size > 1) "_+${names.size - 1}" else ""
        return "$base${extra}_$stamp.zip"
    }

    /** Hapus satu halaman permanen; bila itu halaman terakhir dokumen ikut ke Tempat sampah dan layar ditutup. */
    fun deletePage(d: DocumentEntity, idx: Int) {
        viewModelScope.launch {
            if (repo.deletePage(d, idx)) { openPage.value = null; openDocId.value = null }
        }
    }
    /** Ganti nama halaman dan tunggu selesai (dipakai Rename manager). */
    suspend fun renamePageNow(docId: Long, idx: Int, title: String): Boolean {
        val d = state.value.allDocs.find { it.id == docId } ?: return false
        return repo.savePageTitle(d, idx, title)
    }

    fun savePageTitle(d: DocumentEntity, idx: Int, title: String) { viewModelScope.launch { repo.savePageTitle(d, idx, title) } }
    fun saveNote(d: DocumentEntity, idx: Int, note: String) { viewModelScope.launch { repo.saveNote(d, idx, note) } }
    fun replacePage(d: DocumentEntity, idx: Int, bmp: android.graphics.Bitmap, done: () -> Unit = {}) {
        viewModelScope.launch { repo.replacePage(d, idx, bmp); done() }
    }

    fun openDoc(id: Long) { openPage.value = null; openDocId.value = id }
    fun setCover(d: DocumentEntity, pageIdx: Int) { coverPickId.value = null; viewModelScope.launch { repo.setCover(d, pageIdx) } }
    fun resetCover(d: DocumentEntity) { coverPickId.value = null; viewModelScope.launch { repo.resetCover(d) } }

    fun restoreDoc(d: DocumentEntity) = viewModelScope.launch { repo.restoreDoc(d) }
    fun restoreFolder(f: FolderEntity) = viewModelScope.launch { repo.restoreFolder(f) }
    fun purgeDoc(d: DocumentEntity) = viewModelScope.launch { repo.purgeDoc(d) }
    fun purgeFolder(f: FolderEntity) = viewModelScope.launch { repo.purgeFolder(f) }
    fun emptyTrash() = viewModelScope.launch { repo.emptyTrash() }

    /** Simpan semua halaman hasil scan bulk sebagai satu dokumen di folder yang sedang dibuka. */
    private var savingScan = false

    fun finishScan() {
        val files = scan.resultFiles()
        if (savingScan || files.isEmpty()) return
        savingScan = true
        viewModelScope.launch {
            busy.value = true
            try {
                repo.saveScan(files.map { Uri.fromFile(it) }, null, currentId.value)
                scan.discard()
            } finally { busy.value = false; savingScan = false }
        }
    }

    /** Impor backup Notebloc (.nb-bak); hasil/galat muncul sebagai dialog lewat importReport. */
    fun importBackup(uri: Uri) {
        viewModelScope.launch {
            busy.value = true
            busyText.value = "Memulai impor…"
            try {
                val r = repo.importBackup(uri) { busyText.value = it }
                importReport.value = r.report()
            } catch (e: Throwable) {
                importReport.value = "Impor gagal: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                busy.value = false
                busyText.value = ""
            }
        }
    }

    /** Ekspor semua folder & dokumen ke satu ZIP; hasil/galat muncul sebagai dialog. */
    fun exportBackup(uri: Uri, name: String) {
        viewModelScope.launch {
            busy.value = true
            busyText.value = "Memulai ekspor…"
            ExportGuard.begin(app, name)
            val t0 = System.currentTimeMillis()
            exportProgress.value = ExportProg(0f, "Menghitung perkiraan waktu…")
            val only = pendingExport
            pendingExport = null
            try {
                val r = repo.exportBackup(uri, only, { busyText.value = it; ExportGuard.stage(app, it) }) { done, total ->
                    val frac = if (total > 0) done.toFloat() / total else 0f
                    val eta = if (done < 1) "Menghitung perkiraan waktu…" else {
                        val left = (System.currentTimeMillis() - t0) / done * (total - done) / 1000
                        "Perkiraan sisa: " + (if (left < 60) "±${left.coerceAtLeast(1)} detik" else "±${(left + 30) / 60} menit")
                    }
                    exportProgress.value = ExportProg(frac, eta)
                    ExportGuard.progress(app, done, total, eta)
                }
                ExportGuard.finish(app)
                ExportGuard.done(app, name)
                importReport.value = r.report(name)
            } catch (e: kotlinx.coroutines.CancellationException) {
                // dibatalkan (mis. layar ditutup): penanda dibiarkan agar dilaporkan saat aplikasi dibuka lagi
                throw e
            } catch (e: Throwable) {
                ExportGuard.finish(app)
                ExportGuard.cancelProgress(app)
                // jangan tinggalkan ZIP setengah jadi
                runCatching { android.provider.DocumentsContract.deleteDocument(app.contentResolver, uri) }
                importReport.value = "Ekspor gagal: ${e.message ?: e.javaClass.simpleName}\n\nBerkas ZIP yang belum lengkap sudah dibatalkan."
            } finally {
                busy.value = false
                busyText.value = ""
                exportProgress.value = null
            }
        }
    }
}
