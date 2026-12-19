package com.kataklik.notebloc

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PointF
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class ViewerMode { VIEW, NOTE, RECROP, MARKUP }

val NoteRed = Color(0xFFEF5B5B)

/**
 * Halaman paling dalam: geser antar halaman. Bilah bawah: Hapus, Crop ulang, Markup, Note.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(vm: MainVM, doc: DocumentEntity, startPage: Int, onBack: () -> Unit, onShare: () -> Unit) {
    val pages = remember(doc.id, doc.pageCount, doc.modifiedAt) { vm.repo.pageFiles(doc.id) }
    val pager = rememberPagerState(initialPage = startPage.coerceIn(0, (pages.size - 1).coerceAtLeast(0))) { pages.size }
    val meta by produceState(emptyList<PageEntity>(), doc.id, doc.modifiedAt) { value = vm.repo.pagesOf(doc.id) }
    val pageNo = pager.currentPage
    val curFile = pages.getOrNull(pageNo)
    val cur = meta.firstOrNull { it.fileName == curFile?.name }
    // judul halaman = nama berkas (nama otomatis "Halaman N" tidak ditampilkan sebagai judul)
    val curTitle = curFile?.nameWithoutExtension?.takeIf { !PageNames.isAuto(it) }.orEmpty()

    var mode by remember { mutableStateOf(ViewerMode.VIEW) }
    var editIdx by remember { mutableIntStateOf(0) }
    var noteText by remember { mutableStateOf("") }
    var askDelete by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf("") }

    // OCR offline (ML Kit, model Latin: Inggris + Indonesia). Penutupan recognizer ikut siklus layar.
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ocr = remember { OcrHelper() }
    DisposableEffect(Unit) { onDispose { ocr.close() } }
    var ocrBusy by remember { mutableStateOf(false) }

    fun runOcr() {
        val f = pages.getOrNull(editIdx) ?: return
        if (ocrBusy) return
        ocrBusy = true
        scope.launch {
            val r = ocr.recognize(ctx, f)
            ocrBusy = false
            r.onSuccess { t ->
                if (t.isBlank()) android.widget.Toast.makeText(ctx, "Tidak ada teks terdeteksi", android.widget.Toast.LENGTH_SHORT).show()
                else noteText = if (noteText.isBlank()) t else noteText.trimEnd() + "\n\n" + t
            }.onFailure {
                android.widget.Toast.makeText(ctx, "OCR gagal: ${it.message ?: "tidak diketahui"}", android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    fun closeNote() {
        vm.saveNote(doc, editIdx, noteText)
        mode = ViewerMode.VIEW
    }

    // Kembali: keluar dari mode edit dulu (catatan disimpan otomatis), baru keluar dari viewer
    BackHandler(enabled = mode != ViewerMode.VIEW) {
        if (mode == ViewerMode.NOTE) closeNote() else mode = ViewerMode.VIEW
    }

    when (mode) {
        ViewerMode.RECROP -> RecropScreen(vm, doc, editIdx, pages.getOrNull(editIdx)) { mode = ViewerMode.VIEW }
        ViewerMode.MARKUP -> MarkupScreen(vm, doc, editIdx, pages.getOrNull(editIdx)) { mode = ViewerMode.VIEW }
        else -> Scaffold(
            bottomBar = {
                if (mode == ViewerMode.VIEW) Box(Modifier.fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
                    FloatingBar {
                        BarBtn(onClick = { askDelete = true }) { PathIcon(Ico.DELETE, tint = Teal, size = 22.dp) }
                        BarBtn(onClick = { editIdx = pageNo; mode = ViewerMode.RECROP }) { PathIcon(Ico.CROP, tint = Teal, size = 22.dp) }
                        BarBtn(onClick = { editIdx = pageNo; mode = ViewerMode.MARKUP }) { PathIcon(Ico.EDIT, tint = Teal, size = 22.dp) }
                        BarBtn(onClick = { editIdx = pageNo; noteText = cur?.note.orEmpty(); mode = ViewerMode.NOTE }) {
                            PathIcon(Ico.NOTE, tint = if (!cur?.note.isNullOrBlank()) NoteRed else Teal, size = 22.dp)
                        }
                        BarBtn(onClick = onShare) { Icon(Icons.Default.Share, "Bagikan PDF", tint = Teal) }
                        BarBtn(onClick = { renameText = curFile?.nameWithoutExtension.orEmpty(); renaming = true }) {
                            PathIcon(Ico.RENAME, tint = Teal, size = 22.dp)
                        }
                    }
                }
            }
        ) { pad ->
            Column(Modifier.padding(pad).fillMaxSize().background(Color.Black)) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = mode == ViewerMode.VIEW) { i ->
                        ZoomablePage(pages.getOrNull(i), Modifier.fillMaxSize())
                    }
                    if (mode == ViewerMode.VIEW && (curTitle.isNotBlank() || !cur?.note.isNullOrBlank())) Surface(
                        Modifier.align(Alignment.TopCenter).padding(12.dp),
                        color = Color(0x99000000), shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                            if (curTitle.isNotBlank()) Text(curTitle, color = Color.White, fontSize = 16.sp)
                            if (!cur?.note.isNullOrBlank()) Text(cur?.note.orEmpty(), color = Color(0xFFDDDDDD), fontSize = 13.sp, maxLines = 4)
                        }
                    }
                    Surface(
                        Modifier.align(Alignment.BottomCenter).padding(16.dp),
                        color = Color(0x99000000), shape = RoundedCornerShape(16.dp)
                    ) {
                        Text(
                            "${pageNo + 1} / ${pages.size}", color = Color.White,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                    }
                }
                if (mode == ViewerMode.NOTE) NotePanel(noteText, { noteText = it }, ocrBusy = ocrBusy, onOcr = { runOcr() }, onDone = { closeNote() })
            }
        }
    }

    if (renaming) AlertDialog(
        onDismissRequest = { renaming = false },
        title = { Text("Ganti nama halaman") },
        text = {
            OutlinedTextField(
                value = renameText, onValueChange = { renameText = it }, singleLine = true,
                label = { Text("Nama") }, modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(onClick = { renaming = false; vm.savePageTitle(doc, pageNo, renameText.trim()) }) { Text("Simpan") }
        },
        dismissButton = { TextButton(onClick = { renaming = false }) { Text("Batal") } }
    )

    if (askDelete) AlertDialog(
        onDismissRequest = { askDelete = false },
        title = { Text("Hapus halaman?") },
        text = {
            Text(
                "Halaman ${pageNo + 1} dari ${pages.size} akan dihapus permanen." +
                    if (pages.size <= 1) " Ini halaman terakhir, jadi dokumennya ikut dipindah ke Tempat sampah." else ""
            )
        },
        confirmButton = {
            TextButton(onClick = { askDelete = false; vm.deletePage(doc, pageNo) }) { Text("Hapus", color = Color(0xFFDB3A26)) }
        },
        dismissButton = { TextButton(onClick = { askDelete = false }) { Text("Batal") } }
    )
}

@Composable
private fun PageToolBar(onDelete: () -> Unit, onRecrop: () -> Unit, onMarkup: () -> Unit, onNote: () -> Unit, hasNote: Boolean) {
    Row(
        Modifier.fillMaxWidth().background(LocalGlass.current.color).glassEdge(true).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ToolItem(Ico.DELETE, "Hapus", Modifier.weight(1f), onDelete)
        ToolItem(Ico.CROP, "Crop ulang", Modifier.weight(1f), onRecrop)
        ToolItem(Ico.EDIT, "Markup", Modifier.weight(1f), onMarkup)
        ToolItem(Ico.NOTE, "Note", Modifier.weight(1f), onNote, tint = if (hasNote) NoteRed else Color.White)
    }
}

@Composable
private fun ToolItem(icon: String, label: String, modifier: Modifier, onClick: () -> Unit, tint: Color = Color.White) {
    Column(
        modifier.clickable(onClick = onClick).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        PathIcon(icon, tint = tint)
        Spacer(Modifier.height(2.dp))
        Text(label, color = tint, fontSize = 12.sp, maxLines = 1)
    }
}

/** Panel catatan seperti Notebloc: bilah merah (Note / Copy / Share / Done) + area teks putih. */
@Composable
private fun NotePanel(text: String, onText: (String) -> Unit, ocrBusy: Boolean, onOcr: () -> Unit, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val has = text.isNotBlank()
    Column {
        Row(
            Modifier.fillMaxWidth().background(NoteRed).padding(start = 22.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Note", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (ocrBusy) Column(
                Modifier.padding(horizontal = 12.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                }
                Text("OCR…", color = Color.White, fontSize = 13.sp)
            } else NoteAction(Ico.OCR, "OCR", true, onOcr)
            NoteAction(Ico.COPY, "Copy", has) { clip.setText(AnnotatedString(text)) }
            NoteAction(Ico.SHARE, "Share", has) {
                val i = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                runCatching { ctx.startActivity(Intent.createChooser(i, "Bagikan catatan")) }
            }
            NoteAction(Ico.CHECK, "Done", true, onDone)
        }
        TextField(
            value = text, onValueChange = onText,
            modifier = Modifier.fillMaxWidth().height(170.dp).focusRequester(focus),
            placeholder = { Text("Tulis catatan…") },
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.White, unfocusedContainerColor = Color.White,
                focusedTextColor = Color.Black, unfocusedTextColor = Color.Black,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                cursorColor = Teal
            )
        )
    }
}

@Composable
private fun NoteAction(icon: String, label: String, enabled: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.alpha(if (enabled) 1f else 0.45f).clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        PathIcon(icon)
        Text(label, color = Color.White, fontSize = 13.sp)
    }
}

private fun fullCorners(b: Bitmap): List<PointF> {
    val w = b.width.toFloat(); val h = b.height.toFloat()
    val dx = w * 0.005f; val dy = h * 0.005f
    return listOf(PointF(dx, dy), PointF(w - dx, dy), PointF(w - dx, h - dy), PointF(dx, h - dy))
}

/** Crop ulang halaman yang sudah tersimpan: geser 8 titik, lalu hasilnya menimpa halaman itu. */
@Composable
fun RecropScreen(vm: MainVM, doc: DocumentEntity, idx: Int, file: File?, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var source by remember { mutableStateOf<Bitmap?>(null) }
    var corners by remember { mutableStateOf<List<PointF>>(emptyList()) }
    var busy by remember { mutableStateOf(true) }
    val white = Color.White

    LaunchedEffect(file) {
        busy = true
        val b = withContext(Dispatchers.IO) {
            file?.let { runCatching { BitmapUtils.loadCorrectedBitmap(ctx, Uri.fromFile(it), 4096) }.getOrNull() }
        }
        if (b == null) { onClose(); return@LaunchedEffect }
        source = b
        corners = fullCorners(b)
        busy = false
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF121212)).padding(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClose) { Text("✕", color = white, fontSize = 20.sp) }
            Text("Crop ulang • Halaman ${idx + 1}", color = white, modifier = Modifier.weight(1f))
        }
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
            val b = source
            if (busy || b == null) CircularProgressIndicator(color = Color.Cyan)
            else EightPointCropView(b, corners, { corners = it }, Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(10.dp))
        if (!busy && source != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val pad = PaddingValues(horizontal = 6.dp)
            OutlinedButton(
                onClick = {
                    val b = source ?: return@OutlinedButton
                    scope.launch {
                        busy = true
                        val r = withContext(Dispatchers.Default) { OpenCvExtra.rotate90(b, true) }
                        source = r; corners = fullCorners(r); busy = false
                    }
                },
                contentPadding = pad, modifier = Modifier.weight(1f)
            ) { Text("Putar 90°", color = white, fontSize = 13.sp) }
            OutlinedButton(
                onClick = {
                    val b = source ?: return@OutlinedButton
                    scope.launch {
                        busy = true
                        corners = withContext(Dispatchers.Default) { OpenCvProcessor.detectCorners(b) }
                        busy = false
                    }
                },
                contentPadding = pad, modifier = Modifier.weight(1f)
            ) { Text("Auto-deteksi", color = white, fontSize = 13.sp) }
            OutlinedButton(onClick = onClose, contentPadding = pad, modifier = Modifier.weight(1f)) {
                Text("Batal", color = white, fontSize = 13.sp)
            }
            Button(
                onClick = {
                    val b = source ?: return@Button
                    val c = corners
                    scope.launch {
                        busy = true
                        val out = withContext(Dispatchers.Default) { OpenCvProcessor.warpPerspective(b, c) }
                        vm.replacePage(doc, idx, out) { onClose() }
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = Teal), contentPadding = pad, modifier = Modifier.weight(1f)
            ) { Text("Crop", fontSize = 13.sp) }
        }
    }
}
