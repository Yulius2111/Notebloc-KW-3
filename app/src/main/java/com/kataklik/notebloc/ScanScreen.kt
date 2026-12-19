package com.kataklik.notebloc

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

@Composable
fun ScanScreen(s: ScanSession, onCamera: () -> Unit, onGallery: () -> Unit, onSave: () -> Unit) {
    var confirmExit by remember { mutableStateOf(false) }
    var showFormat by remember { mutableStateOf(false) }
    var showAdjust by remember { mutableStateOf(s.brightness != 0f || s.contrast != 1f) }
    val white = Color.White
    val tealBtn = ButtonDefaults.buttonColors(containerColor = Teal)

    BackHandler {
        if (s.progress != null) {
            // sedang proses otomatis: abaikan
        } else if (s.phase == Phase.EDIT && !s.busy) {
            s.recrop()
        } else if (s.phase == Phase.CROP && s.reEdit) {
            s.skip()
        } else {
            confirmExit = true
        }
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF121212)).padding(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { confirmExit = true }) { Text("✕", color = white, fontSize = 20.sp) }
            Text(
                if (s.phase == Phase.REVIEW) "Review • ${s.results.size} halaman"
                else "Halaman ${s.index + 1} / ${s.sources.size}",
                color = white, modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onCamera) { Text("+ Kamera", color = Color(0xFF4DD0E1)) }
            TextButton(onClick = onGallery) { Text("+ Galeri", color = Color(0xFF4DD0E1)) }
        }

        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
            val prog = s.progress
            when {
                prog != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Color.Cyan)
                    Spacer(Modifier.height(12.dp))
                    Text(prog, color = white)
                    TextButton(onClick = { s.cancelAuto() }) { Text("Batal & lanjut manual", color = Color(0xFF4DD0E1)) }
                }
                s.busy -> CircularProgressIndicator(color = Color.Cyan)
                s.phase == Phase.CROP -> s.source?.let { bmp ->
                    EightPointCropView(bmp, s.corners, { s.corners = it }, Modifier.fillMaxSize())
                }
                s.phase == Phase.EDIT -> s.preview?.let { bmp ->
                    Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                }
                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3), modifier = Modifier.fillMaxSize().padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(s.results, key = { i, f -> f?.path ?: "n$i" }) { i, f ->
                            Column {
                                Box(Modifier.fillMaxWidth().aspectRatio(0.72f).background(Color(0xFF222222))) {
                                    AsyncImage(
                                        model = f, contentDescription = null, contentScale = ContentScale.Fit,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    Text(
                                        "${i + 1}", color = white, fontSize = 12.sp,
                                        modifier = Modifier.align(Alignment.TopStart).background(Color(0x99000000)).padding(4.dp)
                                    )
                                }
                                Row(Modifier.fillMaxWidth()) {
                                    MiniBtn("‹", Modifier.weight(1f)) { s.movePage(i, -1) }
                                    MiniBtn("›", Modifier.weight(1f)) { s.movePage(i, 1) }
                                    MiniBtn("✎", Modifier.weight(1f)) { s.editPage(i) }
                                    MiniBtn("✕", Modifier.weight(1f)) { s.removePage(i) }
                                }
                            }
                        }
                    }
                }
            }

            // Indikator live preview: muncul sebentar saat filter/slider diubah dan gambar dihitung ulang
            if (s.phase == Phase.EDIT && s.previewBusy && !s.busy && s.progress == null) {
                CircularProgressIndicator(
                    Modifier.align(Alignment.TopEnd).padding(12.dp).size(22.dp),
                    color = Color(0xFF4DD0E1), strokeWidth = 2.5.dp
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        if (!s.busy && s.progress == null) when (s.phase) {
            Phase.CROP -> if (s.source != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val pad = PaddingValues(horizontal = 6.dp)
                    OutlinedButton(onClick = { s.rotate() }, contentPadding = pad, modifier = Modifier.weight(1f)) {
                        Text("Putar 90°", color = white, fontSize = 13.sp)
                    }
                    OutlinedButton(onClick = { s.autoDetect() }, contentPadding = pad, modifier = Modifier.weight(1f)) {
                        Text("Auto-deteksi", color = white, fontSize = 13.sp)
                    }
                    OutlinedButton(onClick = { s.skip() }, contentPadding = pad, modifier = Modifier.weight(1f)) {
                        Text(if (s.reEdit) "Batal" else "Lewati", color = white, fontSize = 13.sp)
                    }
                    Button(onClick = { s.confirmCrop() }, colors = tealBtn, contentPadding = pad, modifier = Modifier.weight(1f)) {
                        Text("Crop", fontSize = 13.sp)
                    }
                }
            }

            Phase.EDIT -> Column {
                val chipColors = FilterChipDefaults.filterChipColors(
                    labelColor = white, selectedContainerColor = Teal, selectedLabelColor = white
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Filter utama (pilih satu): Asli / Magic / Abu-abu / YuliusDoc.
                    // Pertajam & Terang/Kontras bisa dipakai bersama filter mana pun.
                    items(ScanFilter.entries) { f ->
                        FilterChip(
                            selected = s.filter == f, colors = chipColors, label = { Text(f.label) },
                            onClick = { s.filter = f; s.refreshPreview() }
                        )
                    }
                    item {
                        FilterChip(
                            selected = s.sharpen, colors = chipColors, label = { Text("Pertajam") },
                            onClick = { s.sharpen = !s.sharpen; s.refreshPreview() }
                        )
                    }
                    item {
                        FilterChip(
                            selected = showAdjust, colors = chipColors, label = { Text("Terang/Kontras") },
                            onClick = {
                                if (showAdjust) {
                                    // OFF: sembunyikan slider DAN kembalikan ke default
                                    showAdjust = false
                                    if (s.brightness != 0f || s.contrast != 1f) {
                                        s.brightness = 0f; s.contrast = 1f
                                        s.refreshPreview()
                                    }
                                } else showAdjust = true
                            }
                        )
                    }
                    // Paling ujung: format hasil (bawaan JPG). Ketuk -> popup format + kualitas + pembanding.
                    item {
                        FilterChip(
                            selected = false, colors = chipColors,
                            label = { Text("Format: " + s.outFormat.label + (if (s.outFormat.lossy) " ${s.outQuality}" else "") + " ▾") },
                            onClick = { showFormat = true }
                        )
                    }
                }
                if (showAdjust) {
                    Text("Kecerahan ${s.brightness.toInt()}", color = white, fontSize = 12.sp)
                    Slider(
                        value = s.brightness, onValueChange = { s.brightness = it },
                        valueRange = -100f..100f, onValueChangeFinished = { s.refreshPreview() }
                    )
                    Text("Kontras ${"%.1f".format(s.contrast)}", color = white, fontSize = 12.sp)
                    Slider(
                        value = s.contrast, onValueChange = { s.contrast = it },
                        valueRange = 0.5f..2f, onValueChangeFinished = { s.refreshPreview() }
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { s.recrop() }) { Text("Crop ulang", color = white) }
                    Button(onClick = { s.saveCurrent() }, colors = tealBtn, modifier = Modifier.weight(1f)) {
                        Text(
                            when {
                                s.reEdit -> "Simpan"
                                s.remaining > 0 -> "Simpan & lanjut (${s.index + 2}/${s.sources.size})"
                                else -> "Simpan & selesai"
                            }
                        )
                    }
                }
                if (!s.reEdit && s.remaining > 0) {
                    OutlinedButton(onClick = { s.saveCurrent(thenAuto = true) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Simpan & proses otomatis sisa (${s.remaining})", color = white)
                    }
                }
            }

            Phase.REVIEW -> Button(
                onClick = onSave, colors = tealBtn, modifier = Modifier.fillMaxWidth(),
                enabled = s.results.isNotEmpty()
            ) { Text("Simpan dokumen (${s.results.size} halaman)") }
        }
    }

    if (showFormat && s.phase == Phase.EDIT) {
        val original by produceState<android.graphics.Bitmap?>(null) { value = s.renderFullForCompare() }
        FormatDialog(
            original = original, format = s.outFormat, quality = s.outQuality,
            onApply = { f, q -> s.outFormat = f; s.outQuality = q; showFormat = false },
            onDismiss = { showFormat = false }
        )
    }

    if (confirmExit) AlertDialog(
        onDismissRequest = { confirmExit = false },
        text = { Text("Buang semua hasil scan yang belum disimpan?") },
        confirmButton = {
            TextButton(onClick = { confirmExit = false; s.discard() }) { Text("Buang", color = Color(0xFFDB3A26)) }
        },
        dismissButton = { TextButton(onClick = { confirmExit = false }) { Text("Lanjut scan") } }
    )
}

@Composable
private fun MiniBtn(label: String, modifier: Modifier, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = modifier.height(34.dp), contentPadding = PaddingValues(0.dp)) {
        Text(label, color = Color.White, fontSize = 16.sp, textAlign = TextAlign.Center)
    }
}
