package com.kataklik.notebloc

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private class Encoded(val bytes: Int, val image: ImageBitmap)

private fun fmtBytes(b: Int): String =
    if (b < 1024 * 1024) String.format(Locale.US, "%.1f KB", b / 1024.0) else String.format(Locale.US, "%.2f MB", b / 1048576.0)

/**
 * Popup format hasil (gaya Squoosh): pilih JPG / PNG / WebP + kualitas; di bawahnya info ukuran langsung
 * dan pembanding Asli vs Hasil (cubit untuk zoom, geser untuk menggeser, tarik garis tengah untuk membandingkan).
 */
@Composable
fun FormatDialog(
    original: Bitmap?,
    format: OutFormat,
    quality: Int,
    onApply: (OutFormat, Int) -> Unit,
    onDismiss: () -> Unit
) {
    var fmt by remember { mutableStateOf(format) }
    var q by remember { mutableIntStateOf(quality) }
    var result by remember { mutableStateOf<Encoded?>(null) }
    var busy by remember { mutableStateOf(true) }
    var baseline by remember { mutableStateOf<Int?>(null) }
    val orig = remember(original) { original?.asImageBitmap() }

    // Pembanding ukuran: JPG kualitas bawaan (88)
    LaunchedEffect(original) {
        if (original != null) baseline = withContext(Dispatchers.Default) {
            ImageCodec.encode(original, OutFormat.JPG, OutFormat.JPG.defaultQuality).size
        }
    }

    // Kompres ulang langsung saat format/kualitas berubah (debounce 250 ms)
    LaunchedEffect(original, fmt, q) {
        if (original == null) return@LaunchedEffect
        busy = true
        if (result != null) delay(250)
        val enc = withContext(Dispatchers.Default) {
            val bytes = ImageCodec.encode(original, fmt, q)
            val dec = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            if (dec == null) null else Encoded(bytes.size, dec.asImageBitmap())
        }
        result = enc
        busy = false
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Color(0xFF121212)) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Format & kualitas hasil", color = Color.White, fontSize = 18.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("✕", color = Color.White, fontSize = 20.sp) }
                }

                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (orig == null) {
                        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = Color.Cyan)
                            Spacer(Modifier.height(8.dp))
                            Text("Menyiapkan gambar…", color = Color.White, fontSize = 13.sp)
                        }
                    } else {
                        CompareView(
                            a = orig, b = result?.image,
                            labelA = "Asli",
                            labelB = if (fmt.lossy) "${fmt.label} $q" else fmt.label,
                            modifier = Modifier.fillMaxSize()
                        )
                        if (busy) CircularProgressIndicator(
                            Modifier.align(Alignment.TopEnd).padding(10.dp).size(22.dp),
                            color = Color(0xFF4DD0E1), strokeWidth = 2.5.dp
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                // ---------- info langsung: kiri = asli, tengah = dimensi, kanan = hasil (di bawah gambar, teks kecil) ----------
                val r = result
                val lbl = if (fmt.lossy) "${fmt.label} $q" else fmt.label
                Row(
                    Modifier.fillMaxWidth().background(Color(0xFF1E1E1E), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.Start) {
                        Text("Asli", color = Color(0xFF9E9E9E), fontSize = 10.sp)
                        Text(baseline?.let { fmtBytes(it) } ?: "…", color = Color.White, fontSize = 12.sp)
                    }
                    Text(
                        if (orig != null) "${orig.width}×${orig.height}" else "", color = Color(0xFFBBBBBB), fontSize = 11.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.weight(1f)
                    )
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                        Text(lbl, color = Color(0xFF9E9E9E), fontSize = 10.sp)
                        if (r != null) {
                            Text(fmtBytes(r.bytes), color = Color.White, fontSize = 12.sp)
                            val base = baseline
                            if (base != null && base > 0) {
                                val d = (r.bytes - base) * 100.0 / base
                                val txt = when {
                                    abs(d) < 0.5 -> "sama"
                                    d < 0 -> String.format(Locale.US, "%.0f%% lebih kecil", -d)
                                    else -> String.format(Locale.US, "%.0f%% lebih besar", d)
                                }
                                Text(txt, color = if (d <= 0) Color(0xFF81C784) else Color(0xFFFFB74D), fontSize = 10.sp)
                            }
                        } else Text("…", color = Color(0xFFBBBBBB), fontSize = 12.sp)
                    }
                }

                Spacer(Modifier.height(6.dp))

                // ---------- pilih format ----------
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutFormat.entries.forEach { f ->
                        FilterChip(
                            selected = fmt == f, label = { Text(f.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                labelColor = Color.White, selectedContainerColor = Teal, selectedLabelColor = Color.White
                            ),
                            onClick = { if (fmt != f) { fmt = f; q = f.defaultQuality } }
                        )
                    }
                }
                if (fmt.lossy) {
                    val hint = if (fmt == OutFormat.WEBP && android.os.Build.VERSION.SDK_INT >= 30) "  (100 = lossless)" else ""
                    Text("Kualitas $q$hint", color = Color.White, fontSize = 12.sp)
                    Slider(
                        value = q.toFloat(), onValueChange = { q = it.roundToInt() },
                        valueRange = 10f..100f
                    )
                } else {
                    Text("PNG tanpa kehilangan kualitas (ukuran besar)", color = Color(0xFFBBBBBB), fontSize = 12.sp,
                        modifier = Modifier.padding(vertical = 8.dp))
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("Batal", color = Color.White) }
                    Button(
                        onClick = { onApply(fmt, q) }, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Teal)
                    ) { Text("Terapkan") }
                }
            }
        }
    }
}

/**
 * Pembanding gaya Squoosh: kiri = Asli, kanan = Hasil kompresi. Satu transformasi untuk keduanya,
 * jadi zoom/geser selalu sejajar. Garis tengah bisa ditarik kiri-kanan. Ketuk dua kali = zoom 1x/3x.
 */
@Composable
private fun CompareView(a: ImageBitmap, b: ImageBitmap?, labelA: String, labelB: String, modifier: Modifier) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var split by remember { mutableFloatStateOf(0.5f) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current

    fun fit(): Float =
        if (boxSize.width == 0 || boxSize.height == 0) 1f
        else min(boxSize.width.toFloat() / a.width, boxSize.height.toFloat() / a.height)

    fun clampPan(p: Offset, z: Float): Offset {
        val dw = a.width * fit() * z
        val dh = a.height * fit() * z
        val mx = max(0f, (dw - boxSize.width) / 2f)
        val my = max(0f, (dh - boxSize.height) / 2f)
        return Offset(p.x.coerceIn(-mx, mx), p.y.coerceIn(-my, my))
    }

    Box(modifier.onSizeChanged { boxSize = it }.clipToBounds().background(Color(0xFF2A2A2A))) {
        Canvas(
            Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = {
                        zoom = if (zoom > 1.05f) 1f else 3f
                        pan = Offset.Zero
                    })
                }
                .pointerInput(Unit) {
                    detectTransformGestures { centroid, panChange, zc, _ ->
                        val nz = (zoom * zc).coerceIn(1f, 16f)
                        val c = Offset(boxSize.width / 2f, boxSize.height / 2f)
                        val rel = centroid - c
                        // titik di bawah jari tetap di tempatnya saat zoom
                        val np = rel - (rel - pan) * (nz / zoom) + panChange
                        zoom = nz
                        pan = clampPan(np, nz)
                    }
                }
        ) {
            val f = fit()
            val dw = a.width * f * zoom
            val dh = a.height * f * zoom
            val x = (boxSize.width - dw) / 2f + pan.x
            val y = (boxSize.height - dh) / 2f + pan.y
            val q = if (f * zoom >= 2f) FilterQuality.None else FilterQuality.Medium
            val dst = IntSize(dw.roundToInt().coerceAtLeast(1), dh.roundToInt().coerceAtLeast(1))
            val off = IntOffset(x.roundToInt(), y.roundToInt())
            val sx = boxSize.width * split
            val w = this.size.width; val h = this.size.height

            if (b == null) {
                drawImage(a, IntOffset.Zero, IntSize(a.width, a.height), off, dst, filterQuality = q)
            } else {
                clipRect(0f, 0f, sx, h) {
                    drawImage(a, IntOffset.Zero, IntSize(a.width, a.height), off, dst, filterQuality = q)
                }
                clipRect(sx, 0f, w, h) {
                    drawImage(b, IntOffset.Zero, IntSize(b.width, b.height), off, dst, filterQuality = q)
                }
            }
        }

        if (b != null) {
            val hw = with(density) { 24.dp.toPx() }
            Box(
                Modifier.offset { IntOffset((boxSize.width * split - hw).roundToInt(), 0) }
                    .width(48.dp).fillMaxHeight()
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures { change, dx ->
                            change.consume()
                            if (boxSize.width > 0) split = (split + dx / boxSize.width).coerceIn(0f, 1f)
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(Modifier.width(2.dp).fillMaxHeight().background(Color.White))
                Box(
                    Modifier.size(34.dp).background(Color(0xCC000000), CircleShape),
                    contentAlignment = Alignment.Center
                ) { Text("‹ ›", color = Color.White, fontSize = 14.sp) }
            }
        }
    }
}
