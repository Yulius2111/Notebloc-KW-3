package com.kataklik.notebloc

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale

val Teal = Color(0xFF0096AB)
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
}

@Composable
fun App(
    vm: MainVM, onScan: () -> Unit, onGallery: () -> Unit,
    onShare: (DocumentEntity) -> Unit, onSavePdf: (DocumentEntity) -> Unit,
    onImport: () -> Unit
) {
    val openId by vm.openDocId.collectAsState()
    val st by vm.state.collectAsState()
    val busy by vm.busy.collectAsState()
    val busyText by vm.busyText.collectAsState()
    val report by vm.importReport.collectAsState()
    val doc = st.allDocs.find { it.id == openId }
    Box(Modifier.fillMaxSize()) {
        if (vm.scan.active) {
            ScanScreen(vm.scan, onCamera = onScan, onGallery = onGallery, onSave = { vm.finishScan() })
        } else if (doc != null) {
            BackHandler { vm.openDocId.value = null }
            ViewerScreen(vm, doc, onBack = { vm.openDocId.value = null }, onShare = { onShare(doc) }, onSavePdf = { onSavePdf(doc) })
        } else {
            HomeScreen(vm, onScan, onGallery, onImport)
        }
        if (busy) Box(Modifier.fillMaxSize().background(Color(0x66000000)), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Color.White)
                if (busyText.isNotBlank()) Text(busyText, color = Color.White, modifier = Modifier.padding(top = 12.dp))
            }
        }
        report?.let { msg ->
            AlertDialog(
                onDismissRequest = { vm.importReport.value = null },
                title = { Text("Impor backup") },
                text = { Text(msg) },
                confirmButton = { TextButton(onClick = { vm.importReport.value = null }) { Text("OK") } }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: MainVM, onScan: () -> Unit, onGallery: () -> Unit, onImport: () -> Unit) {
    val st by vm.state.collectAsState()
    val grid by vm.grid.collectAsState()
    val query by vm.query.collectAsState()
    var searching by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var dlg by remember { mutableStateOf<Dlg?>(null) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    var showSettings by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current

    BackHandler(enabled = searching || st.folderId != null) {
        if (searching) { searching = false; vm.query.value = "" } else vm.up()
    }
    BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }

    val title = if (st.folderId == null) "Dokumen Saya (${st.total})" else st.path.lastOrNull()?.name ?: "Dokumen Saya"
    val white = Color.White

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ModalDrawerSheet {
                Text("Notebloc KW", Modifier.padding(horizontal = 28.dp, vertical = 24.dp), fontSize = 22.sp)
                NavigationDrawerItem(
                    label = { Text("Impor backup (.nb-bak / .zip)") }, selected = false,
                    onClick = { scope.launch { drawer.close() }; onImport() },
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
                NavigationDrawerItem(
                    label = { Text("Ekspor (ZIP) — segera") }, selected = false,
                    onClick = {
                        scope.launch { drawer.close() }
                        android.widget.Toast.makeText(ctx, "Ekspor belum tersedia, fokus impor dulu", android.widget.Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
                NavigationDrawerItem(
                    label = { Text("Pengaturan") }, selected = false,
                    onClick = { scope.launch { drawer.close() }; showSettings = true },
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
            }
        }
    ) {
    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Teal, titleContentColor = white,
                    navigationIconContentColor = white, actionIconContentColor = white
                ),
                navigationIcon = {
                    if (st.folderId != null) IconButton(onClick = { vm.up() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali")
                    } else IconButton(onClick = { scope.launch { drawer.open() } }) {
                        Icon(Icons.Default.Menu, "Menu")
                    }
                },
                title = {
                    if (searching) TextField(
                        value = query, onValueChange = { vm.query.value = it }, singleLine = true,
                        placeholder = { Text("Cari dokumen / folder") },
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                            focusedTextColor = white, unfocusedTextColor = white, cursorColor = white,
                            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                            focusedPlaceholderColor = white.copy(alpha = 0.7f), unfocusedPlaceholderColor = white.copy(alpha = 0.7f)
                        )
                    ) else Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                actions = {
                    IconButton(onClick = {
                        if (searching) { searching = false; vm.query.value = "" } else searching = true
                    }) { Icon(if (searching) Icons.Default.Close else Icons.Default.Search, "Cari") }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Menu") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Folder baru") }, onClick = { menu = false; dlg = Dlg.NewFolder })
                            DropdownMenuItem(text = { Text("Urutkan: nama") }, onClick = { menu = false; vm.sort.value = SortBy.NAME })
                            DropdownMenuItem(text = { Text("Urutkan: tanggal") }, onClick = { menu = false; vm.sort.value = SortBy.DATE })
                            DropdownMenuItem(
                                text = { Text(if (grid) "Tampilan daftar" else "Tampilan grid") },
                                onClick = { menu = false; vm.grid.value = !grid }
                            )
                        }
                    }
                }
            )
        },
        bottomBar = {
            Row(
                Modifier.fillMaxWidth().background(Teal).navigationBarsPadding().padding(12.dp),
                horizontalArrangement = Arrangement.Center
            ) {
                BigBtn(onGallery) {
                    val w = size.width; val h = size.height
                    val p = Path().apply {
                        moveTo(w * .22f, h * .72f); lineTo(w * .42f, h * .38f); lineTo(w * .58f, h * .62f)
                        lineTo(w * .68f, h * .5f); lineTo(w * .8f, h * .72f); close()
                    }
                    drawPath(p, Teal)
                    drawCircle(Teal, radius = h * .07f, center = Offset(w * .7f, h * .3f))
                }
                Spacer(Modifier.width(20.dp))
                BigBtn(onScan) {
                    drawCircle(Teal, radius = size.minDimension * .28f, style = Stroke(width = size.minDimension * .1f))
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            if (st.folders.isEmpty() && st.docs.isEmpty()) Text(
                if (query.isBlank()) "Belum ada isi.\nKamera: foto & scan.\nGaleri: pilih banyak foto sekaligus (bulk)." else "Tidak ditemukan.",
                Modifier.align(Alignment.Center), color = Color.Gray, textAlign = TextAlign.Center
            )
            LazyVerticalGrid(columns = GridCells.Fixed(if (grid) 2 else 1), modifier = Modifier.fillMaxSize()) {
                items(st.folders, key = { "f${it.f.id}" }) { fi ->
                    Cell(
                        grid = grid,
                        thumb = { FolderIcon(Color(fi.f.color), Modifier.size(80.dp, 64.dp)) },
                        title = fi.f.name,
                        lines = listOf("${fi.docCount} Dok, ${fmtSize(fi.size)}"),
                        onClick = { vm.open(fi.f.id); searching = false },
                        actions = listOf(
                            "Ganti nama" to { dlg = Dlg.RenameFolder(fi.f) },
                            "Ubah warna" to { dlg = Dlg.Recolor(fi.f) },
                            "Pindahkan" to { dlg = Dlg.MoveFolder(fi.f) },
                            "Hapus" to { dlg = Dlg.DeleteFolder(fi.f) }
                        )
                    )
                }
                items(st.docs, key = { "d${it.id}" }) { d ->
                    Cell(
                        grid = grid,
                        thumb = {
                            AsyncImage(
                                model = vm.repo.cover(d.id), contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize().border(1.dp, Color.LightGray)
                            )
                        },
                        title = d.title,
                        lines = listOf("Dibuat: ${dateFmt.format(d.createdAt)}", "${d.pageCount} Hal, ${fmtSize(d.sizeBytes)}"),
                        onClick = { vm.openDocId.value = d.id },
                        actions = listOf(
                            "Ganti nama" to { dlg = Dlg.RenameDoc(d) },
                            "Pindahkan" to { dlg = Dlg.MoveDoc(d) },
                            "Hapus" to { dlg = Dlg.DeleteDoc(d) }
                        )
                    )
                }
            }
        }
    }
    }

    if (showSettings) {
        var sel by remember { mutableStateOf(AppSettings.cropEngine(ctx)) }
        AlertDialog(
            onDismissRequest = { showSettings = false },
            title = { Text("Mesin crop") },
            text = {
                Column {
                    CropEngine.values().forEach { e ->
                        Row(
                            Modifier.fillMaxWidth().clickable { sel = e; AppSettings.setCropEngine(ctx, e) }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = sel == e, onClick = { sel = e; AppSettings.setCropEngine(ctx, e) })
                            Column(Modifier.padding(start = 8.dp)) {
                                Text(e.label)
                                Text(e.desc, fontSize = 12.sp, color = Color.Gray)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSettings = false }) { Text("Tutup") } }
        )
    }

    when (val d = dlg) {
        null -> {}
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
        is Dlg.DeleteFolder -> ConfirmDialog("Hapus folder \"${d.f.name}\" beserta seluruh isinya?", { dlg = null }) { vm.deleteFolder(d.f); dlg = null }
        is Dlg.DeleteDoc -> ConfirmDialog("Hapus dokumen \"${d.d.title}\"?", { dlg = null }) { vm.deleteDoc(d.d); dlg = null }
    }
}

@Composable
fun Cell(
    grid: Boolean, thumb: @Composable () -> Unit, title: String, lines: List<String>,
    onClick: () -> Unit, actions: List<Pair<String, () -> Unit>>
) {
    var open by remember { mutableStateOf(false) }
    val menu: @Composable () -> Unit = {
        Box {
            IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, "Opsi") }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                actions.forEach { (l, a) -> DropdownMenuItem(text = { Text(l) }, onClick = { open = false; a() }) }
            }
        }
    }
    if (!grid) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, top = 10.dp, bottom = 10.dp),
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
        Column(Modifier.padding(8.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick)) {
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
fun ConfirmDialog(msg: String, onDismiss: () -> Unit, onOk: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, text = { Text(msg) },
        confirmButton = { TextButton(onClick = onOk) { Text("Hapus", color = Color(0xFFDB3A26)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(vm: MainVM, doc: DocumentEntity, onBack: () -> Unit, onShare: () -> Unit, onSavePdf: () -> Unit) {
    val pages = remember(doc.id, doc.pageCount) { vm.repo.pageFiles(doc.id) }
    val pager = rememberPagerState { pages.size }
    val meta by produceState(emptyList<PageEntity>(), doc.id) { value = vm.repo.pagesOf(doc.id) }
    val cur = meta.getOrNull(pager.currentPage)
    Scaffold(topBar = {
        TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = Teal, titleContentColor = Color.White,
                navigationIconContentColor = Color.White, actionIconContentColor = Color.White
            ),
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali") } },
            title = { Text(doc.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            actions = {
                TextButton(onClick = onSavePdf) { Text("Simpan PDF", color = Color.White) }
                IconButton(onClick = onShare) { Icon(Icons.Default.Share, "Bagikan PDF") }
            }
        )
    }) { pad ->
        Box(Modifier.padding(pad).fillMaxSize().background(Color.Black)) {
            HorizontalPager(pager, Modifier.fillMaxSize()) { i ->
                AsyncImage(
                    model = pages[i], contentDescription = null,
                    contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()
                )
            }
            if (cur != null && (cur.title.isNotBlank() || cur.note.isNotBlank())) Surface(
                Modifier.align(Alignment.TopCenter).padding(12.dp),
                color = Color(0x99000000), shape = RoundedCornerShape(12.dp)
            ) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                    if (cur.title.isNotBlank()) Text(cur.title, color = Color.White, fontSize = 16.sp)
                    if (cur.note.isNotBlank()) Text(cur.note, color = Color(0xFFDDDDDD), fontSize = 13.sp)
                }
            }
            Surface(
                Modifier.align(Alignment.BottomCenter).padding(24.dp),
                color = Color(0x99000000), shape = RoundedCornerShape(16.dp)
            ) {
                Text(
                    "${pager.currentPage + 1} / ${pages.size}", color = Color.White,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }
        }
    }
}
