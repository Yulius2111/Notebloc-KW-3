package com.kataklik.notebloc

import android.Manifest
import android.content.pm.PackageManager
import android.speech.SpeechRecognizer
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Satu halaman yang belum bernama: dokumen + nomor urut (mulai 0) di dokumen itu. */
data class RnItem(val docId: Long, val docTitle: String, val idx: Int)

/**
 * Rename manager. Daftar = semua halaman yang belum bernama (nama otomatis / bawaan kamera / angka saja).
 * Ketuk salah satu -> layar batch: gambar utuh, ketik atau bicara nama, Enter = simpan lalu lanjut ke gambar berikutnya.
 * [scopeDocId] null = semua dokumen; selain itu hanya dokumen itu.
 */
@Composable
fun RenameManagerScreen(vm: MainVM, scopeDocId: Long?, onClose: () -> Unit) {
    var tick by remember { mutableIntStateOf(0) }
    var batchAt by remember { mutableStateOf<Int?>(null) }
    val ctx = LocalContext.current
    val items by produceState<List<RnItem>?>(null, tick, scopeDocId) {
        value = withContext(Dispatchers.IO) {
            vm.state.value.allDocs
                .filter { scopeDocId == null || it.id == scopeDocId }
                .sortedBy { it.title.lowercase() }
                .flatMap { d ->
                    vm.repo.pageFiles(d.id).mapIndexedNotNull { i, f ->
                        if (PageNames.isAuto(f.nameWithoutExtension)) RnItem(d.id, d.title, i) else null
                    }
                }
        }
    }
    val list = items
    val at = batchAt
    if (at != null && list != null && list.isNotEmpty()) {
        BackHandler { batchAt = null; tick++ }
        RenameBatch(vm, list, at, onClose = { batchAt = null; tick++ })
        return
    }
    BackHandler { onClose() }
    Column(Modifier.fillMaxSize().background(Color.White)) {
        Row(
            Modifier.fillMaxWidth().background(Teal).padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali", tint = Color.White) }
            Text(
                "Rename manager" + (list?.let { " (${it.size})" } ?: ""),
                color = Color.White, fontSize = 18.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            if (!list.isNullOrEmpty()) TextButton(onClick = { batchAt = 0 }) { Text("MULAI", color = Color.White) }
        }
        when {
            list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Memeriksa…", color = Color.Gray) }
            list.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Semua halaman sudah punya nama.", color = Color.Gray, modifier = Modifier.padding(24.dp))
            }
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(3), modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                itemsIndexed(list, key = { _, rn -> "${rn.docId}/${rn.idx}" }) { i, rn ->
                    val f = remember(rn.docId, rn.idx, tick) { vm.repo.pageFiles(rn.docId).getOrNull(rn.idx) }
                    Box(Modifier.fillMaxWidth().aspectRatio(1f).background(Color(0xFFEEEEEE)).clickable { batchAt = i }) {
                        AsyncImage(
                            model = ImageRequest.Builder(ctx).data(f).memoryCacheKey("rn|${f?.path}|${f?.lastModified()}").build(),
                            contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
                        )
                        if (scopeDocId == null) Text(
                            rn.docTitle, color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color(0x88000000)).padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RnRoundBtn(active: Boolean, activeColor: Color, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier.size(52.dp).clip(CircleShape).background(if (active) activeColor else Color(0xFF333333)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { content() }
}

@Composable
private fun RenameBatch(vm: MainVM, items: List<RnItem>, start: Int, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val kb = LocalSoftwareKeyboardController.current
    val fm = LocalFocusManager.current
    val voice = remember { VoiceInput(ctx) }
    DisposableEffect(Unit) { onDispose { voice.stop() } }

    var pos by remember { mutableIntStateOf(start.coerceIn(0, items.lastIndex)) }
    var text by remember { mutableStateOf("") }
    var voiceMode by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf(false) }
    var langEn by remember { mutableStateOf(false) }
    val drafts = remember { mutableStateMapOf<Int, String>() }
    val done = remember { mutableStateMapOf<Int, String>() }

    fun toast(m: String) = Toast.makeText(ctx, m, Toast.LENGTH_SHORT).show()
    fun listen() { voice.lang = if (langEn) "en-US" else "id-ID"; voice.start() }

    voice.onState = { listening = it }
    voice.onText = { t, _ -> text = t }
    voice.onIdle = { err ->
        when {
            err == 0 || !voiceMode -> {}
            err == SpeechRecognizer.ERROR_NO_MATCH || err == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                if (text.isBlank()) voice.startDelayed(250)
            err == SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> voice.startDelayed(700)
            err == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> { voiceMode = false; toast("Izin mikrofon belum diberikan") }
            err == -1 -> { voiceMode = false; toast("Pengenal suara Google tidak tersedia di perangkat ini") }
            else -> toast("Pengenal suara berhenti (kode $err). Cek internet / aplikasi Google.")
        }
        Unit
    }

    fun go(n: Int, keepDraft: Boolean = true) {
        if (keepDraft) drafts[pos] = text
        pos = n
        text = drafts[n] ?: done[n] ?: ""
        if (voiceMode) { if (text.isBlank()) listen() else voice.stop() }
    }

    fun nextPending(from: Int): Int? =
        (from + 1 until items.size).firstOrNull { it !in done } ?: (0 until from).firstOrNull { it !in done }

    fun commit() {
        val name = text.trim()
        if (name.isEmpty()) { nextPending(pos)?.let { go(it) }; return }
        voice.stop(); listening = false
        val p = pos
        val rn = items[p]
        scope.launch {
            val ok = vm.renamePageNow(rn.docId, rn.idx, name)
            if (!ok) { toast("Nama tidak valid"); if (voiceMode) listen(); return@launch }
            done[p] = name; drafts.remove(p)
            val nx = nextPending(p)
            if (nx == null) { toast("Semua halaman sudah diberi nama"); onClose() } else go(nx, keepDraft = false)
        }
    }

    fun hapus() { text = ""; drafts.remove(pos); if (voiceMode) listen() }

    fun enterKeyboard() {
        voiceMode = false; voice.stop(); listening = false
        runCatching { focus.requestFocus() }
        kb?.show()
    }
    fun enterVoice() {
        voiceMode = true
        fm.clearFocus()
        kb?.hide()
        listen()
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) enterVoice() else toast("Izin mikrofon ditolak")
    }
    fun micTap() {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permLauncher.launch(Manifest.permission.RECORD_AUDIO); return
        }
        if (!voiceMode) enterVoice() else if (listening) { voice.stop(); listening = false } else listen()
    }

    LaunchedEffect(Unit) { delay(250); enterKeyboard() }

    val item = items[pos]
    val file = remember(pos, done.size) { vm.repo.pageFiles(item.docId).getOrNull(item.idx) }

    Column(Modifier.fillMaxSize().background(Color.Black).imePadding()) {
        Row(Modifier.fillMaxWidth().height(44.dp).background(Color(0xFF111111)), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Tutup", tint = Color.White) }
            Text(
                (if (pos in done) "✓ " else "") + "${pos + 1} / ${items.size}  ·  ${item.docTitle}",
                color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
            )
            if (voiceMode) TextButton(onClick = { langEn = !langEn; if (listening) { listen() } }) {
                Text(if (langEn) "EN" else "ID", color = Color.White)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) { ZoomablePage(file, Modifier.fillMaxSize()) }
        Column(Modifier.fillMaxWidth().background(Color(0xFF1B1B1B)).navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                TextField(
                    value = text, onValueChange = { text = it }, singleLine = true,
                    placeholder = { Text(if (listening) "Mendengarkan…" else if (voiceMode) "Ketuk mik lalu ucapkan nama" else "Ketik nama halaman") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { commit() }),
                    modifier = Modifier.weight(1f).focusRequester(focus).onFocusChanged {
                        if (it.isFocused && voiceMode) { voiceMode = false; voice.stop(); listening = false }
                    },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color(0xFF2A2A2A), unfocusedContainerColor = Color(0xFF2A2A2A),
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White, cursorColor = Color.White,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                        focusedPlaceholderColor = Color.Gray, unfocusedPlaceholderColor = Color.Gray
                    )
                )
                IconButton(onClick = { hapus() }) { Icon(Icons.Default.Close, "Hapus kalimat", tint = Color.White) }
                IconButton(onClick = { commit() }) { LineIcon(LIco.CHECK, tint = Color(0xFF84D955), size = 28.dp) }
            }
            Row(
                Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                RnRoundBtn(false, Teal, { if (pos > 0) go(pos - 1) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Sebelumnya", tint = Color.White) }
                RnRoundBtn(voiceMode, if (listening) Color(0xFFDB3A26) else Teal, { micTap() }) { LineIcon(LIco.MIC, tint = Color.White, size = 26.dp) }
                RnRoundBtn(!voiceMode, Teal, { enterKeyboard() }) { LineIcon(LIco.KEYBOARD, tint = Color.White, size = 26.dp) }
                RnRoundBtn(false, Teal, { if (pos < items.lastIndex) go(pos + 1) }) { Icon(Icons.AutoMirrored.Filled.ArrowForward, "Berikutnya", tint = Color.White) }
            }
        }
    }
}
