package com.kataklik.notebloc

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.File

enum class SortBy { NAME, DATE }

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

class MainVM(app: Application) : AndroidViewModel(app) {
    val repo = Repo(app)
    val scan = ScanSession(app, viewModelScope)
    var pendingCamera: File? = null
    var pdfTarget: DocumentEntity? = null
    val currentId = MutableStateFlow<Long?>(null)
    val query = MutableStateFlow("")
    val sort = MutableStateFlow(SortBy.DATE)
    val grid = MutableStateFlow(false)
    val openDocId = MutableStateFlow<Long?>(null)
    val busy = MutableStateFlow(false)
    val busyText = MutableStateFlow("")
    val importReport = MutableStateFlow<String?>(null)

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
        if (so == SortBy.NAME) {
            fl = fl.sortedBy { it.name.lowercase() }
            dl = dl.sortedBy { it.title.lowercase() }
        } else {
            fl = fl.sortedByDescending { it.createdAt }
            dl = dl.sortedByDescending { it.createdAt }
        }
        val path = generateSequence(fs.find { it.id == cur }) { p -> fs.find { it.id == p.parentId } }.toList().reversed()
        return UiState(cur, path, fl.map { stat(it) }, dl, ds.size, fs, ds)
    }

    fun open(id: Long?) { currentId.value = id; query.value = "" }
    fun up() { currentId.value = state.value.path.dropLast(1).lastOrNull()?.id }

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

    /** Simpan semua halaman hasil scan bulk sebagai satu dokumen di folder yang sedang dibuka. */
    fun finishScan() {
        val files = scan.resultFiles()
        if (files.isEmpty()) return
        viewModelScope.launch {
            busy.value = true
            try {
                repo.saveScan(files.map { Uri.fromFile(it) }, null, currentId.value)
                scan.discard()
            } finally { busy.value = false }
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
            try {
                val r = repo.exportBackup(uri) { busyText.value = it }
                importReport.value = r.report(name)
            } catch (e: Throwable) {
                importReport.value = "Ekspor gagal: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                busy.value = false
                busyText.value = ""
            }
        }
    }
}
