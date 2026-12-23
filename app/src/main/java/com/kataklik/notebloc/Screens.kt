package com.kataklik.notebloc

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.tasks.await
import java.io.File
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale

val Teal: Color get() = AppTheme.accent
val FolderColors = listOf(
    0xFF0096AB, 0xFF4A9EFF, 0xFFDB3A26, 0xFF84D955, 0xFFF2B142,
    0xFFFDF074, 0xFFEB55A3, 0xFF000000, 0xFFD8D8D8
).map { it.toInt() }

private val dateFmt = SimpleDateFormat("yyyy-MM-dd, HH:mm", Locale.getDefault())
fun fmtSize(b: Long): String =
    if (b < 1024 * 1024) "${b / 1024} KB" else String.format(Locale.US, "%.2f MB", b / 1048576.0)

fun pathName(all: List<FolderEntity>, id: Long): String =
    generateSequence(all.find { it.id == id }) { p -> all.find { it.id == p.parentId } }
        .toList().reversed().joinToString(" / ") { it.name }

sealed interface Dlg {
    object NewFolder : Dlg
    data class RenameFolder(val f: FolderEntity) : Dlg
    data class RenameDoc(val d: DocumentEntity) : Dlg
    data class Recolor(val f: FolderEntity) : Dlg
    data class MoveFolder(val f: FolderEntity) : Dlg
    data class MoveDoc(val d: DocumentEntity) : Dlg
    data class DeleteFolder(val f: FolderEntity) : Dlg
    data class DeleteDoc(val d: DocumentEntity) : Dlg
    data class DeleteSel(val n: Int) : Dlg
    object MoveSel : Dlg
    object Settings : Dlg
    object DriveRoleDlg : Dlg
}

@Composable
fun App(
    vm: MainVM, onScan: () -> Unit, onGallery: () -> Unit,
    onShare: (DocumentEntity) -> Unit, onShareMany: (List<DocumentEntity>) -> Unit,
    onImport: () -> Unit, onExport: () -> Unit, onSystemCamera: () -> Unit = {}
) {
    val cameraOpen by vm.cameraOpen.collectAsState()
    val openId by vm.openDocId.collectAsState()
    val st by vm.state.collectAsState()
    val busy by vm.busy.collectAsState()
    val busyText by vm.busyText.collectAsState()
    val report by vm.importReport.collectAsState()
    val showTrash by vm.showTrash.collectAsState()
    val exportAlert by vm.exportAlert.collectAsState()
    val doc = st.allDocs.find { it.id == openId }
    val openPage by vm.openPage.collectAsState()
    val pickId by vm.coverPickId.collectAsState()
    val pickDoc = st.allDocs.find { it.id == pickId }
    val glass by vm.glass.collectAsState()
    val migrating by vm.migrating.collectAsState()
    val rscope by vm.renameScope.collectAsState()
    val rsv = rscope

    val driveUi by vm.driveUi.collectAsState()
    driveUi?.let { DriveDialog(it, vm) }
    CompositionLocalProvider(LocalGlass provides glass) {
    Box(Modifier.fillMaxSize()) {
        if (migrating) {
            Column(
                Modifier.fillMaxSize().background(Color.White).clickable(enabled = false) {},
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator(color = Teal)
                Spacer(Modifier.height(16.dp))
                Text("Merapikan berkas (nama asli, catatan, thumbnail)…", color = Color.Gray, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 32.dp))
            }
        } else if (cameraOpen) {
            CameraScreen(
                onDone = { uris -> vm.cameraOpen.value = false; if (uris.isNotEmpty()) vm.scan.start(uris) },
                onCancel = { vm.cameraOpen.value = false },
                onFallback = { vm.cameraOpen.value = false; onSystemCamera() }
            )
        } else if (vm.scan.active) {
            ScanScreen(vm.scan, onCamera = onScan, onGallery = onGallery, onSave = { vm.finishScan() })
        } else if (rsv != null) {
            RenameManagerScreen(vm, rsv.docId, onClose = { vm.renameScope.value = null })
        } else if (pickDoc != null) {
            // mode "Ganti thumbnail": ketuk halaman = jadi thumbnail dokumen
            BackHandler { vm.coverPickId.value = null }
            DocGridScreen(
                vm, pickDoc, pickCover = true, onBack = { vm.coverPickId.value = null },
                onShare = {}, onOpen = { vm.setCover(pickDoc, it) }, onAuto = { vm.resetCover(pickDoc) }
            )
        } else if (doc != null && openPage != null) {
            BackHandler { vm.openPage.value = null }
            ViewerScreen(vm, doc, startPage = openPage ?: 0, onBack = { vm.openPage.value = null }, onShare = { onShare(doc) })
        } else if (doc != null) {
            BackHandler { vm.openDocId.value = null }
            DocGridScreen(
                vm, doc, pickCover = false, onBack = { vm.openDocId.value = null },
                onShare = { onShare(doc) }, onOpen = { vm.openPage.value = it },
                onReorder = { vm.reorderPages(doc, it) }
            )
        } else if (showTrash) {
            TrashScreen(vm)
        } else {
            HomeScreen(vm, onScan, onGallery, onImport, onExport, onShareMany)
        }
        if (busy) {
            // selama sibuk: sentuhan, geseran (drawer) dan tombol kembali diblokir
            BackHandler { }
            val prog by vm.exportProgress.collectAsState()
            Box(
                Modifier.fillMaxSize().background(Color(0x99000000))
                    .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } },
                contentAlignment = Alignment.Center
            ) {
                Column(Modifier.padding(horizontal = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Color.White)
                    if (busyText.isNotBlank()) Text(
                        busyText, color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp)
                    )
                    prog?.let { Text(it.eta, color = Color.White, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp)) }
                }
                prog?.let {
                    LinearProgressIndicator(
                        progress = { it.frac }, color = Color.White, trackColor = Color(0x55FFFFFF),
                        modifier = Modifier.fillMaxWidth().height(6.dp).align(Alignment.BottomCenter)
                    )
                }
            }
        }
        report?.let { msg ->
            AlertDialog(
                onDismissRequest = { vm.importReport.value = null },
                title = { Text("Impor / ekspor backup") },
                text = { Text(msg) },
                confirmButton = { TextButton(onClick = { vm.importReport.value = null }) { Text("OK") } }
            )
        }
        // Ekspor sebelumnya terhenti (aplikasi tertutup paksa / berhenti): popup dengan tombol ✕ untuk menutup
        exportAlert?.let { msg ->
            AlertDialog(
                onDismissRequest = { vm.exportAlert.value = null },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Ekspor tidak selesai", Modifier.weight(1f), color = Color(0xFFDB3A26))
                        IconButton(onClick = { vm.exportAlert.value = null }) { Icon(Icons.Default.Close, "Tutup") }
                    }
                },
                text = { Text(msg) },
                confirmButton = {}
            )
        }
    }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    vm: MainVM, onScan: () -> Unit, onGallery: () -> Unit, onImport: () -> Unit, onExport: () -> Unit,
    onShareMany: (List<DocumentEntity>) -> Unit
) {
    val st by vm.state.collectAsState()
    val grid by vm.grid.collectAsState()
    val query by vm.query.collectAsState()
    var searching by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var dlg by remember { mutableStateOf<Dlg?>(null) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val sel by vm.selected.collectAsState()
    val selecting = sel.isNotEmpty()
    val noteIds by vm.noteDocIds.collectAsState()
    val role by vm.driveRole.collectAsState()

    // ---------- Google Drive: minta izin (sekali), lalu jalankan aksi ----------
    val driveCtx = androidx.compose.ui.platform.LocalContext.current
    val driveScope = rememberCoroutineScope()
    var pendingDrive by remember { mutableStateOf<DriveAction?>(null) }
    val authLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()
    ) { res ->
        val a = pendingDrive
        pendingDrive = null
        if (a != null && res.resultCode == android.app.Activity.RESULT_OK) vm.driveStart(a)
        else vm.driveUi.value = DriveUi.Result("Dibatalkan", "Izin Google Drive tidak diberikan.")
    }
    fun startDrive(a: DriveAction) {
        // Client hanya boleh Restore: tampilkan pesan penolakan tanpa meminta izin Google dulu
        if (role == DriveRole.CLIENT && a != DriveAction.RESTORE) { vm.driveStart(a); return }
        vm.driveUi.value = DriveUi.Working("Menghubungkan ke Google…")
        driveScope.launch {
            val r = runCatching {
                com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(driveCtx)
                    .authorize(DriveAuth.request()).await()
            }
            r.onFailure { vm.driveUi.value = DriveUi.Result("Gagal masuk Google", it.message ?: it.javaClass.simpleName) }
            r.onSuccess { res ->
                val pi = res.pendingIntent
                if (res.hasResolution() && pi != null) {
                    pendingDrive = a
                    authLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(pi.intentSender).build())
                } else vm.driveStart(a)
            }
        }
    }
    // jumlah halaman yang belum bernama (dihitung hanya saat menu kiri dibuka)
    val unnamedN by produceState(0, drawer.currentValue, st.allDocs) {
        value = if (drawer.currentValue == DrawerValue.Open) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            st.allDocs.sumOf { d -> vm.repo.pageFiles(d.id).count { PageNames.isAuto(it.nameWithoutExtension) } }
        } else value
    }
    val tFolders by vm.trashFolders.collectAsState()
    val tDocs by vm.trashDocs.collectAsState()
    val trashN = trashTop(tFolders, tDocs).let { it.first.size + it.second.size }

    // seret-lepas: urutan sementara selama/ sesaat setelah diseret (sebelum tersimpan di DB)
    val gridState = rememberLazyGridState()
    val drag = remember { GridDragState() }
    var ovF by remember { mutableStateOf<List<Long>?>(null) }
    var ovD by remember { mutableStateOf<List<Long>?>(null) }
    LaunchedEffect(st.folderId, query) { ovF = null; ovD = null }
    LaunchedEffect(st.folders, st.docs) {
        if (!drag.active) {
            if (ovF != null && ovF == st.folders.map { it.f.id }) ovF = null
            if (ovD != null && ovD == st.docs.map { it.id }) ovD = null
        }
    }
    val shownFolders = remember(st.folders, ovF) {
        ovF?.let { ids ->
            val m = st.folders.associateBy { it.f.id }
            ids.mapNotNull { m[it] } + st.folders.filter { it.f.id !in ids }
        } ?: st.folders
    }
    val shownDocs = remember(st.docs, ovD) {
        ovD?.let { ids ->
            val m = st.docs.associateBy { it.id }
            ids.mapNotNull { m[it] } + st.docs.filter { it.id !in ids }
        } ?: st.docs
    }

    BackHandler(enabled = searching || st.folderId != null) {
        if (searching) { searching = false; vm.query.value = "" } else vm.up()
    }
    BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }
    BackHandler(enabled = selecting) { vm.clearSel() }

    val title = if (st.folderId == null) "Dokumen Saya (${st.total})" else st.path.lastOrNull()?.name ?: "Dokumen Saya"
    val white = Color.White

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ModalDrawerSheet(modifier = Modifier.width(300.dp)) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Row(Modifier.padding(horizontal = 28.dp, vertical = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Notebloc KW2", fontSize = 22.sp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        if (role == DriveRole.ADMIN) "admin" else "client",
                        color = Color.White, fontSize = 12.sp,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0xFF1E6FE0))
                            .padding(horizontal = 10.dp, vertical = 3.dp)
                    )
                }
                DrawerRow(LIco.IMPORT, "Impor backup (.nb-bak / .zip)") { scope.launch { drawer.close() }; onImport() }
                DrawerRow(LIco.EXPORT, "Ekspor (ZIP)") { scope.launch { drawer.close() }; vm.pendingExport = null; onExport() }
                DrawerRow(LIco.TRASH, "Tempat sampah" + if (trashN > 0) " ($trashN)" else "") { scope.launch { drawer.close() }; vm.showTrash.value = true }
                DrawerRow(LIco.SLIDERS, "Pengaturan") { scope.launch { drawer.close() }; dlg = Dlg.Settings }
                HorizontalDivider(Modifier.padding(horizontal = 28.dp, vertical = 8.dp), thickness = 0.5.dp)
                Text(
                    "Backup management", color = Color.Gray, fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 6.dp)
                )
                DrawerRow(LIco.USER, "Peran perangkat: " + if (role == DriveRole.ADMIN) "Admin" else "Client") {
                    scope.launch { drawer.close() }; dlg = Dlg.DriveRoleDlg
                }
                DrawerRow(LIco.CLOUD_DOWN, "Restore dari Google Drive") { scope.launch { drawer.close() }; startDrive(DriveAction.RESTORE) }
                DrawerRow(LIco.TRASH, "Kosongkan folder Dihapus (Drive)", danger = role == DriveRole.ADMIN, dim = role != DriveRole.ADMIN) {
                    scope.launch { drawer.close() }; startDrive(DriveAction.EMPTY)
                }
                HorizontalDivider(Modifier.padding(horizontal = 28.dp, vertical = 8.dp), thickness = 0.5.dp)
                DrawerRow(LIco.PENCIL, "Rename manager" + if (unnamedN > 0) " ($unnamedN)" else "") {
                    scope.launch { drawer.close() }; vm.renameScope.value = RenameScope(null)
                }
                }
                Text(
                    "Versi " + AppSettings.versionText(ctx), color = Color.Gray, fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 16.dp)
                )
            }
        }
    ) {
    Scaffold(
        topBar = {
            if (selecting) TopAppBar(
                modifier = Modifier.glassEdge(false),
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = LocalGlass.current.color, titleContentColor = white,
                    navigationIconContentColor = white, actionIconContentColor = white
                ),
                navigationIcon = { IconButton(onClick = { vm.clearSel() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Batal pilih") } },
                title = { Text("${sel.size} dipilih") },
                actions = {
                    val total = st.folders.size + st.docs.size
                    TextButton(onClick = { if (sel.size >= total) vm.clearSel() else vm.selectAllVisible() }) {
                        Text(if (sel.size >= total) "BATAL PILIH SEMUA" else "PILIH SEMUA", color = white)
                    }
                }
            )
        },
        bottomBar = {
            if (selecting) SelectionBar(
                single = sel.size == 1,
                onDelete = { dlg = Dlg.DeleteSel(sel.size) },
                onMove = { dlg = Dlg.MoveSel },
                onShare = { onShareMany(vm.selectedDocs()) },
                onRename = {
                    when (val x = vm.singleSelected()) {
                        is FolderEntity -> dlg = Dlg.RenameFolder(x)
                        is DocumentEntity -> dlg = Dlg.RenameDoc(x)
                        else -> {}
                    }
                    vm.clearSel()
                },
                onExport = { vm.pendingExport = vm.selectedExport(); vm.clearSel(); onExport() }
            )
        }
    ) { pad ->
        Box(Modifier.fillMaxSize()) {
            if (st.folders.isEmpty() && st.docs.isEmpty()) Text(
                if (query.isBlank()) "Belum ada isi.\nKamera: foto & scan.\nGaleri: pilih banyak foto sekaligus (bulk)." else "Tidak ditemukan.",
                Modifier.align(Alignment.Center), color = Color.Gray, textAlign = TextAlign.Center
            )
            LazyVerticalGrid(
                columns = GridCells.Fixed(if (grid) 2 else 1), state = gridState,
                contentPadding = PaddingValues(top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + (if (selecting) 4.dp else 84.dp)),
                modifier = Modifier.fillMaxSize().gridReorder(
                    grid = gridState, drag = drag, scope = scope, enabled = query.isBlank(),
                    canSwap = { a, b -> (a as String).first() == (b as String).first() },
                    onSwap = { a, b ->
                        val ka = a as String; val kb = b as String
                        if (ka.startsWith("f")) {
                            ovF = moveItem(ovF ?: st.folders.map { it.f.id }, ka.drop(1).toLong(), kb.drop(1).toLong())
                        } else {
                            ovD = moveItem(ovD ?: st.docs.map { it.id }, ka.drop(1).toLong(), kb.drop(1).toLong())
                        }
                    },
                    onDrop = {
                        if (ovF != null || ovD != null)
                            vm.saveOrder(ovF ?: st.folders.map { it.f.id }, ovD ?: st.docs.map { it.id })
                    }
                )
            ) {
                items(shownFolders, key = { "f${it.f.id}" }) { fi ->
                    Cell(
                        modifier = Modifier.dragItem("f${fi.f.id}", gridState, drag),
                        grid = grid,
                        thumb = { FolderIcon(folderTint(fi.f.color), Modifier.size(80.dp, 64.dp)) },
                        title = fi.f.name,
                        lines = listOf("${fi.docCount} Dok, ${fmtSize(fi.size)}"),
                        selecting = selecting, checked = "f${fi.f.id}" in sel,
                        onLong = { vm.toggleSel("f${fi.f.id}") },
                        onClick = { if (selecting) vm.toggleSel("f${fi.f.id}") else { vm.open(fi.f.id); searching = false } },
                        actions = listOf(
                            "Ganti nama" to { dlg = Dlg.RenameFolder(fi.f) },
                            "Ubah warna" to { dlg = Dlg.Recolor(fi.f) },
                            "Pindahkan" to { dlg = Dlg.MoveFolder(fi.f) },
                            "Hapus" to { dlg = Dlg.DeleteFolder(fi.f) }
                        )
                    )
                }
                items(shownDocs, key = { "d${it.id}" }) { d ->
                    Cell(
                        modifier = Modifier.dragItem("d${d.id}", gridState, drag),
                        grid = grid,
                        thumb = {
                            Box(Modifier.fillMaxSize()) {
                                // thumbnail dibuat sendiri saat pertama diperlukan (disimpan di cache), bukan bagian data
                                val coverFile by produceState<File?>(null, d.id, d.modifiedAt) { value = vm.repo.cover(d.id) }
                                AsyncImage(
                                    model = ImageRequest.Builder(ctx).data(coverFile).setParameter("v", coverFile?.lastModified() ?: 0L).build(),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize().border(1.dp, Color.LightGray)
                                )
                                if (d.id in noteIds) NoteBadge(Modifier.align(Alignment.BottomStart).padding(3.dp))
                            }
                        },
                        title = d.title,
                        lines = listOf("Dibuat: ${dateFmt.format(d.createdAt)}", "${d.pageCount} Hal, ${fmtSize(d.sizeBytes)}"),
                        selecting = selecting, checked = "d${d.id}" in sel,
                        onLong = { vm.toggleSel("d${d.id}") },
                        onClick = { if (selecting) vm.toggleSel("d${d.id}") else vm.openDoc(d.id) },
                        actions = listOf(
                            "Ganti nama" to { dlg = Dlg.RenameDoc(d) },
                            "Pindahkan" to { dlg = Dlg.MoveDoc(d) },
                            "Hapus" to { dlg = Dlg.DeleteDoc(d) },
                            "Ganti thumbnail" to { vm.coverPickId.value = d.id }
                        )
                    )
                }
            }

            // ---------- bilah melayang di bawah (menggantikan bilah biru atas + bawah) ----------
            if (!selecting) Column(
                Modifier.align(Alignment.BottomCenter), horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (searching) {
                    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
                    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                    Surface(
                        shape = RoundedCornerShape(16.dp), color = Color.White, shadowElevation = 6.dp,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp)
                    ) {
                        TextField(
                            value = query, onValueChange = { vm.query.value = it }, singleLine = true,
                            placeholder = { Text("Cari dokumen / folder") },
                            modifier = Modifier.fillMaxWidth().focusRequester(focus),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
                            )
                        )
                    }
                }
                FloatingBar {
                    BarBtn(onClick = {
                        if (st.folderId != null) vm.up() else scope.launch { drawer.open() }
                    }) {
                        Icon(
                            if (st.folderId != null) Icons.AutoMirrored.Filled.ArrowBack else Icons.Default.Menu,
                            if (st.folderId != null) "Kembali" else "Menu", tint = Teal
                        )
                    }
                    BarBtn(onClick = {
                        if (searching) { searching = false; vm.query.value = "" } else searching = true
                    }) { Icon(if (searching) Icons.Default.Close else Icons.Default.Search, "Cari", tint = Teal) }
                    BarBtn(onClick = onGallery) {
                        Canvas(Modifier.fillMaxSize()) {
                            val w = size.width; val h = size.height
                            val p = Path().apply {
                                moveTo(w * .22f, h * .72f); lineTo(w * .42f, h * .38f); lineTo(w * .58f, h * .62f)
                                lineTo(w * .68f, h * .5f); lineTo(w * .8f, h * .72f); close()
                            }
                            drawPath(p, Teal)
                            drawCircle(Teal, radius = h * .07f, center = Offset(w * .7f, h * .3f))
                        }
                    }
                    BarBtn(onClick = onScan) {
                        Canvas(Modifier.fillMaxSize()) {
                            drawCircle(Teal, radius = size.minDimension * .28f, style = Stroke(width = size.minDimension * .1f))
                        }
                    }
                    Box {
                        BarBtn(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Menu lain", tint = Teal) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            MenuRow(LIco.FOLDER_PLUS, "Folder baru") { menu = false; dlg = Dlg.NewFolder }
                            MenuDivider()
                            MenuRow(LIco.SORT_BARS, "Urutkan: nama") { menu = false; vm.setSort(SortBy.NAME) }
                            MenuDivider()
                            MenuRow(LIco.CALENDAR, "Urutkan: tanggal") { menu = false; vm.setSort(SortBy.DATE) }
                            MenuDivider()
                            MenuRow(if (grid) LIco.LIST else LIco.GRID, if (grid) "Tampilan daftar" else "Tampilan grid") { menu = false; vm.grid.value = !grid }
                            if (role == DriveRole.ADMIN && st.folderId == null) {
                                MenuDivider()
                                MenuRow(LIco.CLOUD_UP, "Backup ke Google Drive") { menu = false; startDrive(DriveAction.BACKUP) }
                            }
                        }
                    }
                }
            }
        }
    }
    }

    when (val d = dlg) {
        null -> {}
        is Dlg.DeleteSel -> ConfirmDialog(
            "Pindahkan ${d.n} item terpilih ke Tempat sampah?\nDihapus permanen setelah ${Repo.TRASH_DAYS} hari.", { dlg = null }, "Hapus"
        ) { vm.deleteSelected(); dlg = null }
        Dlg.MoveSel -> {
            val (fids, _) = remember(sel) { sel.filter { it.startsWith("f") }.map { it.drop(1).toLong() } to 0 }
            val excl = remember(sel, st.allFolders) { (fids + fids.flatMap { descendantIds(st.allFolders, it) }).toSet() }
            MoveDialog(st.allFolders, excl, { dlg = null }) { vm.moveSelected(it); dlg = null }
        }
        Dlg.Settings -> {
            val cur by vm.glass.collectAsState()
            AlertDialog(
                onDismissRequest = { dlg = null }, title = { Text("Pengaturan") },
                text = {
                    Column {
                        Text("Tampilan bar (atas, bawah, judul & info halaman)", fontSize = 14.sp, color = Color.Gray)
                        Spacer(Modifier.height(8.dp))
                        GlassPreset.values().forEach { p ->
                            Row(
                                Modifier.fillMaxWidth().clickable { vm.setGlass(p) }.padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = p == cur, onClick = { vm.setGlass(p) })
                                Box(
                                    Modifier.size(56.dp, 28.dp).clip(RoundedCornerShape(4.dp))
                                        .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color.White, Color(0xFF9E9E9E))))
                                        .background(p.color)
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(p.label)
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { dlg = null }) { Text("Tutup") } }
            )
        }
        Dlg.DriveRoleDlg -> AlertDialog(
            onDismissRequest = { dlg = null }, title = { Text("Peran perangkat") },
            text = {
                Column {
                    listOf(
                        DriveRole.ADMIN to "Admin: bisa Backup, Restore, dan Kosongkan folder Dihapus. Pakai di perangkat utama.",
                        DriveRole.CLIENT to "Client: hanya bisa Restore (mengambil dari Drive). Tidak bisa mengubah isi Drive."
                    ).forEach { (r, desc) ->
                        Row(
                            Modifier.fillMaxWidth().clickable { vm.setDriveRole(r) }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = role == r, onClick = { vm.setDriveRole(r) })
                            Spacer(Modifier.width(8.dp))
                            Text(desc, fontSize = 14.sp)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { dlg = null }) { Text("Tutup") } }
        )
        Dlg.NewFolder -> NewFolderDialog({ dlg = null }) { n, c -> vm.createFolder(n, c); dlg = null }
        is Dlg.RenameFolder -> NameDialog("Ganti nama folder", d.f.name, { dlg = null }) { vm.renameFolder(d.f, it); dlg = null }
        is Dlg.RenameDoc -> NameDialog("Ganti nama dokumen", d.d.title, { dlg = null }) { vm.renameDoc(d.d, it); dlg = null }
        is Dlg.Recolor -> {
            var c by remember { mutableIntStateOf(d.f.color) }
            AlertDialog(
                onDismissRequest = { dlg = null }, title = { Text("Ubah warna") },
                text = { ColorPicker(c) { c = it } },
                confirmButton = { TextButton(onClick = { vm.recolorFolder(d.f, c); dlg = null }) { Text("OK") } },
                dismissButton = { TextButton(onClick = { dlg = null }) { Text("Batal") } }
            )
        }
        is Dlg.MoveFolder -> MoveDialog(
            st.allFolders, (listOf(d.f.id) + descendantIds(st.allFolders, d.f.id)).toSet(), { dlg = null }
        ) { vm.moveFolder(d.f, it); dlg = null }
        is Dlg.MoveDoc -> MoveDialog(st.allFolders, emptySet(), { dlg = null }) { vm.moveDoc(d.d, it); dlg = null }
        is Dlg.DeleteFolder -> ConfirmDialog("Pindahkan folder \"${d.f.name}\" beserta seluruh isinya ke Tempat sampah?\nDihapus permanen setelah ${Repo.TRASH_DAYS} hari.", { dlg = null }, "Hapus") { vm.deleteFolder(d.f); dlg = null }
        is Dlg.DeleteDoc -> ConfirmDialog("Pindahkan dokumen \"${d.d.title}\" ke Tempat sampah?\nDihapus permanen setelah ${Repo.TRASH_DAYS} hari.", { dlg = null }, "Hapus") { vm.deleteDoc(d.d); dlg = null }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Cell(
    grid: Boolean, thumb: @Composable () -> Unit, title: String, lines: List<String>,
    onClick: () -> Unit, actions: List<Pair<String, () -> Unit>>,
    selecting: Boolean = false, checked: Boolean = false, onLong: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var open by remember { mutableStateOf(false) }
    val menu: @Composable () -> Unit = if (selecting) {
        { Checkbox(checked = checked, onCheckedChange = { onClick() }, modifier = Modifier.padding(end = 8.dp)) }
    } else { {
        Box {
            IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, "Opsi") }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                actions.forEachIndexed { i, (l, a) ->
                    if (i > 0) MenuDivider()
                    MenuRow(iconForAction(l), l, danger = l == "Hapus") { open = false; a() }
                }
            }
        }
    } }
    if (!grid) {
        Column(modifier) {
            Row(
                Modifier.fillMaxWidth().background(if (checked) Teal.copy(alpha = 0.13f) else Color.Transparent)
                    .combinedClickable(onClick = onClick, onLongClick = onLong).padding(start = 16.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(100.dp, 90.dp), contentAlignment = Alignment.Center) { thumb() }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, fontSize = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(6.dp))
                    lines.forEach { Text(it, fontSize = 14.sp, color = Color.Gray) }
                }
                menu()
            }
            HorizontalDivider()
        }
    } else {
        Column(
            modifier.padding(8.dp).clip(RoundedCornerShape(8.dp))
                .background(if (checked) Teal.copy(alpha = 0.13f) else Color.Transparent)
                .combinedClickable(onClick = onClick, onLongClick = onLong)
        ) {
            Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) { thumb() }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    lines.forEach { Text(it, fontSize = 12.sp, color = Color.Gray, maxLines = 1) }
                }
                menu()
            }
        }
    }
}

@Composable
fun FolderIcon(color: Color, modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        drawRoundRect(color, Offset(0f, 0f), Size(w * .45f, h * .3f), CornerRadius(h * .08f))
        drawRoundRect(color, Offset(0f, h * .14f), Size(w, h * .86f), CornerRadius(h * .1f))
    }
}

@Composable
fun BigBtn(onClick: () -> Unit, draw: DrawScope.() -> Unit) {
    Box(Modifier.size(72.dp, 56.dp).clip(RoundedCornerShape(10.dp)).background(Color.White).clickable(onClick = onClick)) {
        Canvas(Modifier.fillMaxSize(), onDraw = draw)
    }
}

@Composable
fun ColorPicker(sel: Int, onPick: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FolderColors.chunked(5).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { c ->
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).background(Color(c))
                            .border(if (c == sel) 4.dp else 0.dp, Color.Gray, CircleShape)
                            .clickable { onPick(c) }
                    )
                }
            }
        }
    }
}

@Composable
fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var t by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) },
        text = { OutlinedTextField(value = t, onValueChange = { t = it }, singleLine = true) },
        confirmButton = { TextButton(onClick = { if (t.isNotBlank()) onOk(t.trim()) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } }
    )
}

@Composable
fun NewFolderDialog(onDismiss: () -> Unit, onOk: (String, Int) -> Unit) {
    var t by remember { mutableStateOf("") }
    var c by remember { mutableIntStateOf(FolderColors[4]) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("Folder baru") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                OutlinedTextField(value = t, onValueChange = { t = it }, singleLine = true, label = { Text("Nama folder") })
                ColorPicker(c) { c = it }
            }
        },
        confirmButton = { TextButton(onClick = { if (t.isNotBlank()) onOk(t.trim(), c) }) { Text("Buat") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } }
    )
}

@Composable
fun MoveDialog(all: List<FolderEntity>, exclude: Set<Long>, onDismiss: () -> Unit, onPick: (Long?) -> Unit) {
    val options = remember(all, exclude) {
        listOf<Pair<Long?, String>>(null to "Dokumen Saya") +
            all.filter { it.id !in exclude }.map { it.id to pathName(all, it.id) }.sortedBy { it.second.lowercase() }
    }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("Pindahkan ke…") },
        text = {
            LazyColumn {
                items(options) { (id, label) ->
                    Text(label, Modifier.fillMaxWidth().clickable { onPick(id) }.padding(vertical = 12.dp))
                    HorizontalDivider()
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } }
    )
}

@Composable
fun ConfirmDialog(msg: String, onDismiss: () -> Unit, okLabel: String = "Hapus", onOk: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, text = { Text(msg) },
        confirmButton = { TextButton(onClick = onOk) { Text(okLabel, color = Color(0xFFDB3A26)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } }
    )
}

private val pageDateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())

/** Judul bilah atas: kecil dan boleh 2 baris supaya nama dokumen selalu terbaca. */
@Composable
internal fun BarTitle(t: String) =
    Text(
        t, fontSize = 18.sp, lineHeight = 21.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
        style = LocalTextStyle.current.copy(shadow = LocalGlass.current.textShadow)
    )

/**
 * Isi dokumen = grid 2 kolom thumbnail halaman (nomor, tanggal, ukuran). Ketuk halaman -> viewer yang bisa digeser.
 * pickCover = true: dipakai untuk "Ganti thumbnail" (ketuk halaman = jadikan thumbnail dokumen).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocGridScreen(
    vm: MainVM, doc: DocumentEntity, pickCover: Boolean,
    onBack: () -> Unit, onShare: () -> Unit, onOpen: (Int) -> Unit, onAuto: () -> Unit = {},
    onReorder: (List<Int>) -> Unit = {}
) {
    val pages = remember(doc.id, doc.pageCount, doc.modifiedAt) { vm.repo.pageFiles(doc.id) }
    val meta by produceState(emptyList<PageEntity>(), doc.id, doc.modifiedAt) { value = vm.repo.pagesOf(doc.id) }
    val byName = remember(meta) { meta.associateBy { it.fileName } }
    // urutan sementara saat diseret; ditandai modifiedAt dokumen sehingga otomatis tidak berlaku setelah tersimpan
    val gridState = rememberLazyGridState()
    val drag = remember { GridDragState() }
    val scope = rememberCoroutineScope()
    var ov by remember { mutableStateOf<Pair<Long, List<Int>>?>(null) }
    val order = ov?.takeIf { it.first == doc.modifiedAt }?.second ?: pages.indices.toList()
    val ctxG = androidx.compose.ui.platform.LocalContext.current
    val stamps = remember(pages) { pages.map { it.lastModified() } }
    // pencarian di dalam dokumen: halaman yang cocok (judul / catatan / teks OCR) diberi bingkai oranye.
    // Awalnya terisi dari kata yang tadi dicari di daftar.
    var q by remember(doc.id) { mutableStateOf(vm.query.value) }
    var searchOpen by remember(doc.id) { mutableStateOf(vm.query.value.isNotBlank()) }
    fun pageHit(f: File, e: PageEntity?): Boolean {
        val t = q.trim()
        if (t.isEmpty()) return false
        return f.nameWithoutExtension.contains(t, true) || e?.note?.contains(t, true) == true || e?.ocr?.contains(t, true) == true
    }
    LaunchedEffect(q, meta) {
        if (q.isNotBlank()) {
            val first = order.indexOfFirst { pageHit(pages[it], byName[pages[it].name]) }
            if (first >= 0) runCatching { gridState.animateScrollToItem(first) }
        }
    }
    Scaffold { pad ->
      Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2), state = gridState,
            modifier = Modifier.fillMaxSize().gridReorder(
                grid = gridState, drag = drag, scope = scope, enabled = !pickCover,
                canSwap = { _, _ -> true },
                onSwap = { a, b ->
                    val ia = (a as String).drop(1).toInt(); val ib = (b as String).drop(1).toInt()
                    ov = doc.modifiedAt to moveItem(order, ia, ib)
                },
                onDrop = {
                    val o = ov
                    if (o != null && o.first == doc.modifiedAt && o.second != pages.indices.toList()) onReorder(o.second)
                }
            ),
            contentPadding = PaddingValues(
                start = 4.dp, end = 4.dp,
                top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 72.dp
            ),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            itemsIndexed(order, key = { _, old -> "p$old" }) { pos, old ->
                val f = pages[old]
                // File sama-path-nya setelah di-rename -> kunci cache wajib memuat cap waktu berkas, kalau tidak gambar lama menempel
                val stamp = stamps.getOrElse(old) { 0L }
                val pageReq = remember(f.path, stamp) {
                    ImageRequest.Builder(ctxG).data(f).setParameter("v", stamp)
                        .memoryCacheKey("pg|${f.path}|$stamp").crossfade(false).build()
                }
                val e = byName[f.name]
                val pageTitle = f.nameWithoutExtension
                val ts = e?.createdAt?.takeIf { it > 0 } ?: doc.createdAt
                val glass = LocalGlass.current
                val dens = LocalDensity.current
                var topPx by remember { mutableIntStateOf(0) }
                var botPx by remember { mutableIntStateOf(0) }
                val hasTitle = !PageNames.isAuto(pageTitle)
                val canBlur = glass.blurDp > 0 && android.os.Build.VERSION.SDK_INT >= 31
                val shadowStyle = LocalTextStyle.current.copy(shadow = glass.textShadow)
                BoxWithConstraints(
                    Modifier.dragItem("p$old", gridState, drag)
                        .fillMaxWidth().aspectRatio(1f).background(Color(0xFFEEEEEE)).clickable { onOpen(pos) }
                ) {
                    val cw = maxWidth
                    val chh = maxHeight
                    AsyncImage(
                        model = pageReq, contentDescription = null,
                        contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
                    )
                    // kaca buram: salinan gambar yang diburamkan hanya di area strip (Android 12+)
                    if (canBlur && hasTitle && topPx > 0) Box(
                        Modifier.align(Alignment.TopCenter).fillMaxWidth().height(with(dens) { topPx.toDp() }).clipToBounds()
                    ) {
                        AsyncImage(
                            model = pageReq, contentDescription = null, contentScale = ContentScale.Crop,
                            modifier = Modifier.requiredSize(cw, chh).align(Alignment.TopStart)
                                .blur(glass.blurDp.dp, BlurredEdgeTreatment.Rectangle)
                        )
                    }
                    if (canBlur && botPx > 0) Box(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(with(dens) { botPx.toDp() }).clipToBounds()
                    ) {
                        AsyncImage(
                            model = pageReq, contentDescription = null, contentScale = ContentScale.Crop,
                            modifier = Modifier.requiredSize(cw, chh).align(Alignment.BottomStart)
                                .blur(glass.blurDp.dp, BlurredEdgeTreatment.Rectangle)
                        )
                    }
                    // judul halaman di atas (maks. 2 baris), seperti Notebloc asli
                    if (hasTitle) Box(
                        Modifier.align(Alignment.TopCenter).fillMaxWidth().onSizeChanged { topPx = it.height }
                            .background(glass.color).glassEdge(false)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            pageTitle, color = Color.White, fontSize = 16.sp, lineHeight = 19.sp,
                            textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = shadowStyle
                        )
                    }
                    // nomor + tanggal + ukuran di bawah: font 12sp supaya selalu muat satu baris
                    Row(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { botPx = it.height }
                            .background(glass.color).glassEdge(true)
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.border(1.dp, Color.White).padding(horizontal = 3.dp)) {
                            Text("%02d".format(pos + 1), color = Color.White, fontSize = 13.sp, style = shadowStyle)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "${pageDateFmt.format(ts)}, ${fmtSize(f.length())}", color = Color.White,
                            fontSize = 12.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                            style = shadowStyle, modifier = Modifier.weight(1f, fill = false)
                        )
                    }
                    // halaman punya catatan -> ikon note merah (seperti Notebloc asli), di kiri bawah di atas strip info
                    if (!e?.note.isNullOrBlank()) NoteBadge(
                        Modifier.align(Alignment.BottomStart).padding(start = 4.dp, bottom = with(dens) { botPx.toDp() } + 4.dp)
                    )
                    // hasil pencarian -> bingkai oranye
                    if (pageHit(f, e)) Box(Modifier.fillMaxSize().border(4.dp, Color(0xFFF26B1D)))
                }
            }
        }
        FloatingBar(Modifier.align(Alignment.BottomCenter)) {
            BarBtn(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali", tint = Teal) }
            Text(
                if (pickCover) "Pilih thumbnail: ${doc.title}" else doc.title,
                color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 110.dp).padding(horizontal = 4.dp),
                style = LocalTextStyle.current.copy(shadow = LocalGlass.current.textShadow)
            )
            if (pickCover) TextButton(onClick = onAuto, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("OTOMATIS", color = Color.White, fontSize = 13.sp)
            } else {
                BarBtn(onClick = { if (searchOpen) { searchOpen = false; q = "" } else searchOpen = true }) {
                    Icon(if (searchOpen) Icons.Default.Close else Icons.Default.Search, "Cari", tint = Teal)
                }
                BarBtn(onClick = onShare) { Icon(Icons.Default.Share, "Bagikan PDF", tint = Teal) }
                var docMenu by remember { mutableStateOf(false) }
                Box {
                    BarBtn(onClick = { docMenu = true }) { Icon(Icons.Default.MoreVert, "Menu lain", tint = Teal) }
                    DropdownMenu(expanded = docMenu, onDismissRequest = { docMenu = false }) {
                        MenuRow(LIco.PENCIL, "Rename manager") { docMenu = false; vm.renameScope.value = RenameScope(doc.id) }
                    }
                }
            }
        }
        if (searchOpen && !pickCover) {
            val focus = remember { androidx.compose.ui.focus.FocusRequester() }
            LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
            Surface(
                shape = RoundedCornerShape(16.dp), color = Color.White, shadowElevation = 6.dp,
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, bottom = 64.dp).fillMaxWidth()
            ) {
                TextField(
                    value = q, onValueChange = { q = it }, singleLine = true,
                    placeholder = { Text("Cari di halaman (judul, catatan, teks OCR)") },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
                    )
                )
            }
        }
      }
    }
}

/** Item teratas di Tempat sampah: yang induknya tidak ikut terhapus bersamaan (stempel waktu berbeda). */
fun trashTop(tf: List<FolderEntity>, td: List<DocumentEntity>): Pair<List<FolderEntity>, List<DocumentEntity>> {
    val byId = tf.associateBy { it.id }
    val fs = tf.filter { f -> val p = f.parentId?.let { byId[it] }; p == null || p.deletedAt != f.deletedAt }
    val ds = td.filter { d -> val p = d.folderId?.let { byId[it] }; p == null || p.deletedAt != d.deletedAt }
    return fs.sortedByDescending { it.deletedAt } to ds.sortedByDescending { it.deletedAt }
}

private fun trashLeft(deletedAt: Long?): String {
    val t = deletedAt ?: return ""
    val ms = Repo.TRASH_MS - (System.currentTimeMillis() - t)
    val days = Math.ceil(ms / 86_400_000.0).toInt()
    val when_ = dateFmt.format(t)
    return if (days <= 0) "Dihapus $when_ • segera dihapus permanen" else "Dihapus $when_ • sisa $days hari"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(vm: MainVM) {
    val tf by vm.trashFolders.collectAsState()
    val td by vm.trashDocs.collectAsState()
    val (folders, docs) = remember(tf, td) { trashTop(tf, td) }
    val n = folders.size + docs.size
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    BackHandler { vm.showTrash.value = false }

    Scaffold(topBar = {
        TopAppBar(
            modifier = Modifier.glassEdge(false),
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = LocalGlass.current.color, titleContentColor = Color.White,
                navigationIconContentColor = Color.White, actionIconContentColor = Color.White
            ),
            navigationIcon = { IconButton(onClick = { vm.showTrash.value = false }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali") } },
            title = { Text("Tempat sampah ($n)") },
            actions = {
                if (n > 0) TextButton(onClick = {
                    confirm = "Hapus permanen SEMUA isi Tempat sampah ($n item)? Tidak bisa dibatalkan." to { vm.emptyTrash() }
                }) { Text("Kosongkan", color = Color.White) }
            }
        )
    }) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            if (n == 0) Text(
                "Tempat sampah kosong.\nItem yang dihapus disimpan di sini ${Repo.TRASH_DAYS} hari sebelum dihapus permanen.",
                Modifier.align(Alignment.Center).padding(24.dp), color = Color.Gray, textAlign = TextAlign.Center
            )
            LazyColumn(Modifier.fillMaxSize()) {
                items(folders, key = { "tf${it.id}" }) { f ->
                    val inside = remember(tf, td) {
                        val ids = listOf(f.id) + descendantIds(tf, f.id)
                        td.count { it.folderId in ids }
                    }
                    TrashRow(
                        thumb = { FolderIcon(folderTint(f.color), Modifier.size(64.dp, 52.dp)) },
                        title = f.name,
                        line1 = "Folder • $inside dokumen",
                        line2 = trashLeft(f.deletedAt),
                        onRestore = { vm.restoreFolder(f) },
                        onPurge = {
                            confirm = "Hapus permanen folder \"${f.name}\" beserta isinya? Tidak bisa dibatalkan." to { vm.purgeFolder(f) }
                        }
                    )
                }
                items(docs, key = { "td${it.id}" }) { d ->
                    TrashRow(
                        thumb = {
                            val coverFile by produceState<File?>(null, d.id) { value = vm.repo.cover(d.id) }
                            AsyncImage(
                                model = coverFile, contentDescription = null, contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize().border(1.dp, Color.LightGray)
                            )
                        },
                        title = d.title,
                        line1 = "${d.pageCount} Hal, ${fmtSize(d.sizeBytes)}",
                        line2 = trashLeft(d.deletedAt),
                        onRestore = { vm.restoreDoc(d) },
                        onPurge = {
                            confirm = "Hapus permanen dokumen \"${d.title}\"? Tidak bisa dibatalkan." to { vm.purgeDoc(d) }
                        }
                    )
                }
            }
        }
    }

    confirm?.let { (msg, act) ->
        ConfirmDialog(msg, { confirm = null }, "Hapus permanen") { act(); confirm = null }
    }
}

@Composable
private fun TrashRow(
    thumb: @Composable () -> Unit, title: String, line1: String, line2: String,
    onRestore: () -> Unit, onPurge: () -> Unit
) {
    Column {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(72.dp, 64.dp), contentAlignment = Alignment.Center) { thumb() }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(line1, fontSize = 13.sp, color = Color.Gray)
                Text(line2, fontSize = 12.sp, color = Color.Gray)
            }
        }
        Row(Modifier.fillMaxWidth().padding(end = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onRestore) { Text("Pulihkan") }
            TextButton(onClick = onPurge) { Text("Hapus permanen", color = Color(0xFFDB3A26)) }
        }
        HorizontalDivider()
    }
}

/** Bilah bawah saat mode pilih: Hapus, Pindahkan, Bagikan, Lainnya (Ganti nama bila satu item, Ekspor). */
@Composable
private fun SelectionBar(
    single: Boolean, onDelete: () -> Unit, onMove: () -> Unit, onShare: () -> Unit,
    onRename: () -> Unit, onExport: () -> Unit
) {
    var more by remember { mutableStateOf(false) }
    @Composable
    fun Item(label: String, icon: @Composable () -> Unit, onClick: () -> Unit) {
        Column(
            Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            icon()
            Text(label, color = Color.White, fontSize = 12.sp)
        }
    }
    Row(
        Modifier.fillMaxWidth().background(LocalGlass.current.color).glassEdge(true).navigationBarsPadding().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        Item("Hapus", { Icon(Icons.Default.Delete, null, tint = Color.White) }, onDelete)
        Item("Pindahkan", { Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = Color.White) }, onMove)
        Item("Bagikan", { Icon(Icons.Default.Share, null, tint = Color.White) }, onShare)
        Box {
            Item("Lainnya", { Icon(Icons.Default.MoreVert, null, tint = Color.White) }) { more = true }
            DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                if (single) { MenuRow(LIco.PENCIL, "Ganti nama") { more = false; onRename() }; MenuDivider() }
                MenuRow(LIco.EXPORT, "Ekspor (ZIP)") { more = false; onExport() }
            }
        }
    }
}

/** Lencana catatan: kotak putih tipis dengan ikon note merah (penanda "ada isinya"). */
@Composable
fun NoteBadge(modifier: Modifier = Modifier) {
    Box(
        modifier.size(28.dp).background(Color(0xF2FFFFFF), RoundedCornerShape(4.dp)),
        contentAlignment = Alignment.Center
    ) { PathIcon(Ico.NOTE, tint = NoteRed, size = 22.dp) }
}

@Composable
fun DriveDialog(ui: DriveUi, vm: MainVM) {
    when (ui) {
        is DriveUi.Working -> AlertDialog(
            onDismissRequest = {},
            title = { Text("Google Drive") },
            text = {
                Column {
                    Text(ui.text)
                    Spacer(Modifier.height(12.dp))
                    if (ui.total > 0) LinearProgressIndicator(progress = ui.done.toFloat() / ui.total, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    if (ui.total > 0) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "${ui.done}/${ui.total} berkas · " +
                                if (ui.etaSec >= 0) "perkiraan sisa ${fmtEta(ui.etaSec)}" else "menghitung perkiraan waktu…",
                            fontSize = 13.sp, color = Color.Gray
                        )
                    }
                    if (ui.files.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        // "ticker" berjalan ke bawah: berkas terbaru di atas, yang lama bergeser turun dan memudar
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFFF1F1F1)).padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            ui.files.forEachIndexed { i, name ->
                                Text(
                                    name, fontSize = 13.sp, maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    color = Color.Black.copy(alpha = (1f - i * 0.12f).coerceAtLeast(0.15f)),
                                    modifier = Modifier.padding(vertical = 1.dp)
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { vm.driveCancel() }) { Text("Batal") } }
        )
        is DriveUi.Result -> AlertDialog(
            onDismissRequest = { vm.driveUi.value = null },
            title = { Text(ui.title) },
            text = { Text(ui.text) },
            confirmButton = { TextButton(onClick = { vm.driveUi.value = null }) { Text("OK") } }
        )
        is DriveUi.ConfirmDeletes -> AlertDialog(
            onDismissRequest = { vm.driveUi.value = null },
            title = { Text("Pindahkan ${ui.count} item ke Dihapus?") },
            text = { Text("${ui.count} item yang kamu hapus di aplikasi akan dipindah ke folder merah \"Dihapus\" di Drive (tidak dihapus permanen). Lanjutkan Backup?") },
            confirmButton = { TextButton(onClick = { vm.driveStart(DriveAction.BACKUP, true) }) { Text("Lanjutkan") } },
            dismissButton = { TextButton(onClick = { vm.driveUi.value = null }) { Text("Batal") } }
        )
        DriveUi.ConfirmEmpty -> AlertDialog(
            onDismissRequest = { vm.driveUi.value = null },
            title = { Text("Kosongkan folder Dihapus?") },
            text = { Text("Semua yang ada di folder Dihapus di Drive akan dihapus PERMANEN dan tidak bisa dikembalikan.") },
            confirmButton = { TextButton(onClick = { vm.driveStart(DriveAction.EMPTY, true) }) { Text("Hapus permanen", color = Color(0xFFDB3A26)) } },
            dismissButton = { TextButton(onClick = { vm.driveUi.value = null }) { Text("Batal") } }
        )
    }
}

/** 75 -> "1 mnt 15 dtk", 3700 -> "1 jam 1 mnt". */
fun fmtEta(sec: Long): String = when {
    sec < 60 -> "${sec.coerceAtLeast(1)} dtk"
    sec < 3600 -> "${sec / 60} mnt ${sec % 60} dtk"
    else -> "${sec / 3600} jam ${(sec % 3600) / 60} mnt"
}
