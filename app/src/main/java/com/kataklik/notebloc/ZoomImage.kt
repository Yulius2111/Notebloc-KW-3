package com.kataklik.notebloc

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Gambar halaman: [img] hasil decode (bisa diperkecil), [w]/[h] = ukuran piksel ASLI berkas. */
private class LoadedPage(val img: ImageBitmap, val w: Float, val h: Float)

private fun loadPage(ctx: android.content.Context, f: File): LoadedPage? {
    val bmp = runCatching { BitmapUtils.loadCorrectedBitmap(ctx, Uri.fromFile(f), 4096) }.getOrNull() ?: return null
    val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeFile(f.path, o)
    val origLong = max(o.outWidth, o.outHeight).toFloat()
    val k = if (origLong > 0f) origLong / max(bmp.width, bmp.height) else 1f
    return LoadedPage(bmp.asImageBitmap(), bmp.width * k, bmp.height * k)
}

/**
 * Halaman yang bisa di-zoom.
 * - Cubit dua jari: zoom bebas dari ukuran "pas layar" sampai 200% piksel (1 piksel gambar = 2 piksel layar).
 * - Ketuk dua kali di mana pun: selalu ke 100% piksel (1 piksel gambar = 1 piksel layar) di titik yang diketuk.
 *   Ketuk dua kali lagi saat sudah tepat 100%: kembali ke ukuran pas layar.
 * - Saat belum di-zoom, geser satu jari tetap dipakai pager (pindah halaman).
 */
@Composable
fun ZoomablePage(file: File?, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val stamp = file?.lastModified() ?: 0L
    val loaded by produceState<LoadedPage?>(null, file?.path, stamp) {
        value = null
        value = file?.let { f -> withContext(Dispatchers.IO) { loadPage(ctx, f) } }
    }
    val ld = loaded
    var box by remember { mutableStateOf(IntSize.Zero) }
    var userScale by remember(ld) { mutableStateOf<Float?>(null) }   // null = pas layar
    var pan by remember(ld) { mutableStateOf(Offset.Zero) }

    Box(modifier.onSizeChanged { box = it }.clipToBounds(), contentAlignment = Alignment.Center) {
        if (ld == null) {
            CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center))
            return@Box
        }
        fun fit(): Float =
            if (box.width == 0 || box.height == 0) 1f else min(box.width / ld.w, box.height / ld.h)
        fun maxScale(): Float = max(2f, fit())
        fun cur(): Float = userScale ?: fit()
        fun clampPan(p: Offset, s: Float): Offset {
            val mx = max(0f, (ld.w * s - box.width) / 2f)
            val my = max(0f, (ld.h * s - box.height) / 2f)
            return Offset(p.x.coerceIn(-mx, mx), p.y.coerceIn(-my, my))
        }
        /** Ubah skala ke [ns] dengan titik [focal] (koordinat layar) tetap di bawah jari. */
        fun zoomTo(ns: Float, focal: Offset, extraPan: Offset = Offset.Zero) {
            val s = cur()
            val c = Offset(box.width / 2f, box.height / 2f)
            val rel = focal - c
            val np = rel - (rel - pan) * (ns / s) + extraPan
            if (ns <= fit() + 0.0005f) { userScale = null; pan = Offset.Zero }
            else { userScale = ns; pan = clampPan(np, ns) }
        }

        Canvas(
            Modifier.fillMaxSize()
                .pointerInput(ld) {
                    detectTapGestures(onDoubleTap = { tap ->
                        val s = cur()
                        if (abs(s - 1f) < 0.02f && fit() < 0.98f) {
                            userScale = null; pan = Offset.Zero            // 100% -> pas layar
                        } else {
                            zoomTo(1f.coerceIn(fit(), maxScale()), tap)    // apa pun -> 100% piksel
                        }
                    })
                }
                .pointerInput(ld) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val ev = awaitPointerEvent()
                            val pressed = ev.changes.count { it.pressed }
                            val zc = ev.calculateZoom()
                            val pc = ev.calculatePan()
                            if ((zc != 1f || pc != Offset.Zero) && (pressed >= 2 || userScale != null)) {
                                val ns = (cur() * zc).coerceIn(fit(), maxScale())
                                zoomTo(ns, ev.calculateCentroid(useCurrent = false), pc)
                                ev.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } while (ev.changes.any { it.pressed })
                    }
                }
        ) {
            val s = userScale ?: fit()
            val dw = ld.w * s
            val dh = ld.h * s
            val x = (size.width - dw) / 2f + pan.x
            val y = (size.height - dh) / 2f + pan.y
            drawImage(
                ld.img, IntOffset.Zero, IntSize(ld.img.width, ld.img.height),
                IntOffset(x.roundToInt(), y.roundToInt()),
                IntSize(dw.roundToInt().coerceAtLeast(1), dh.roundToInt().coerceAtLeast(1)),
                filterQuality = if (s >= 1f) FilterQuality.Low else FilterQuality.Medium
            )
        }
    }
}
