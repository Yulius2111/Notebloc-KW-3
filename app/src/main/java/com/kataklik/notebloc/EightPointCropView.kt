package com.kataklik.notebloc

import android.graphics.Bitmap
import android.graphics.PointF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Gambar abu-abu kecil untuk mendeteksi tepi kertas saat garis digeser (magnet). */
private class EdgeMap(bitmap: Bitmap) {
    val gs: Float
    val w: Int
    val h: Int
    private val gray: IntArray

    init {
        gs = min(1f, 640f / max(bitmap.width, bitmap.height))
        w = max(1, (bitmap.width * gs).toInt())
        h = max(1, (bitmap.height * gs).toInt())
        val small = Bitmap.createScaledBitmap(bitmap, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        gray = IntArray(w * h) {
            val c = px[it]
            (((c shr 16) and 255) * 299 + ((c shr 8) and 255) * 587 + (c and 255) * 114) / 1000
        }
        if (small !== bitmap) small.recycle()
    }

    /** Sampel abu-abu di koordinat bitmap asli (bilinear). Di luar gambar = -1. */
    fun sample(x: Float, y: Float): Float {
        val fx = x * gs - 0.5f
        val fy = y * gs - 0.5f
        if (fx < 0f || fy < 0f || fx > w - 1f || fy > h - 1f) return -1f
        val x0 = fx.toInt(); val y0 = fy.toInt()
        val x1 = min(x0 + 1, w - 1); val y1 = min(y0 + 1, h - 1)
        val ax = fx - x0; val ay = fy - y0
        val top = gray[y0 * w + x0] * (1 - ax) + gray[y0 * w + x1] * ax
        val bot = gray[y1 * w + x0] * (1 - ax) + gray[y1 * w + x1] * ax
        return top * (1 - ay) + bot * ay
    }

    /**
     * Cari offset (satuan piksel bitmap asli) sepanjang normal (nx,ny) dari garis a-b
     * yang paling mirip tepi kertas, dalam rentang +-radius dari [raw]. null bila tak ada.
     */
    fun findEdge(a: PointF, b: PointF, nx: Float, ny: Float, raw: Float, radius: Float): Float? {
        val len = hypot(b.x - a.x, b.y - a.y)
        if (len < 20f) return null
        val samples = 28
        val step = 1f / gs                       // 1 piksel gambar kecil
        val half = 2.5f / gs                     // baseline gradien
        val n = (radius / step).toInt()
        var bestScore = 0f
        var bestOff: Float? = null
        for (k in -n..n) {
            val off = raw + k * step
            var sum = 0f; var cnt = 0
            for (i in 0 until samples) {
                val t = 0.1f + 0.8f * i / (samples - 1)      // abaikan ujung (dekat sudut)
                val px = a.x + (b.x - a.x) * t + nx * off
                val py = a.y + (b.y - a.y) * t + ny * off
                val g1 = sample(px + nx * half, py + ny * half)
                val g0 = sample(px - nx * half, py - ny * half)
                if (g1 < 0f || g0 < 0f) continue
                sum += g1 - g0; cnt++
            }
            if (cnt < samples / 2) continue
            // gradien bertanda: tepi kertas konsisten sepanjang garis, garis teks saling meniadakan
            val strength = abs(sum / cnt)
            val score = strength * (1f - 0.5f * abs(k * step) / radius)
            if (strength >= 10f && score > bestScore) { bestScore = score; bestOff = off }
        }
        return bestOff
    }
}

private fun lineIntersect(p: PointF, d: PointF, q: PointF, e: PointF): PointF? {
    val den = d.x * e.y - d.y * e.x
    if (abs(den) < 1e-4f * hypot(d.x, d.y) * hypot(e.x, e.y)) return null
    val t = ((q.x - p.x) * e.y - (q.y - p.y) * e.x) / den
    return PointF(p.x + d.x * t, p.y + d.y * t)
}

private fun distToSegment(p: Offset, a: Offset, b: Offset): Float {
    val abx = b.x - a.x; val aby = b.y - a.y
    val l2 = abx * abx + aby * aby
    val t = if (l2 == 0f) 0f else (((p.x - a.x) * abx + (p.y - a.y) * aby) / l2).coerceIn(0f, 1f)
    return hypot(p.x - (a.x + abx * t), p.y - (a.y + aby * t))
}

@Composable
fun EightPointCropView(
    bitmap: Bitmap,
    initialCorners: List<PointF>,
    onCornersChanged: (List<PointF>) -> Unit,
    modifier: Modifier = Modifier
) {
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    val edgeMap = remember(bitmap) { EdgeMap(bitmap) }
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current.density
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    var corners by remember(initialCorners) { mutableStateOf(initialCorners) }
    var activeHandle by remember { mutableIntStateOf(-1) }

    val scale = remember(viewSize, bitmap) {
        if (viewSize.width == 0 || viewSize.height == 0) 1f
        else min(viewSize.width.toFloat() / bitmap.width, viewSize.height.toFloat() / bitmap.height)
    }
    val offsetX = (viewSize.width - bitmap.width * scale) / 2f
    val offsetY = (viewSize.height - bitmap.height * scale) / 2f

    fun toScreen(pt: PointF) = Offset(pt.x * scale + offsetX, pt.y * scale + offsetY)

    fun clampBitmap(x: Float, y: Float) = PointF(
        x.coerceIn(0f, bitmap.width.toFloat()),
        y.coerceIn(0f, bitmap.height.toFloat())
    )

    fun inside(p: PointF) = p.x >= -0.5f && p.y >= -0.5f &&
        p.x <= bitmap.width + 0.5f && p.y <= bitmap.height + 0.5f

    Box(modifier = modifier.onSizeChanged { viewSize = it }) {
        Image(
            bitmap = imageBitmap,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        )

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(scale, offsetX, offsetY) {
                    // keadaan satu kali drag
                    var startCorners: List<PointF> = emptyList()
                    var total = Offset.Zero          // total geser (piksel layar) sejak sentuh
                    var snapped = false

                    /** Geser garis tepi [e] (0..3 = sisi c[e]->c[e+1]) sejauh d sepanjang normalnya,
                     *  tetap sejajar; sudut ikut menggeser di sepanjang sisi tetangga. */
                    fun moveEdge(e: Int, d: Float, n: PointF): List<PointF>? {
                        val c = startCorners
                        val i0 = e; val i1 = (e + 1) % 4
                        val prev = c[(e + 3) % 4]; val next = c[(e + 2) % 4]
                        val a = PointF(c[i0].x + n.x * d, c[i0].y + n.y * d)
                        val dir = PointF(c[i1].x - c[i0].x, c[i1].y - c[i0].y)
                        val p0 = lineIntersect(a, dir, prev, PointF(c[i0].x - prev.x, c[i0].y - prev.y))
                            ?: PointF(c[i0].x + n.x * d, c[i0].y + n.y * d)
                        val p1 = lineIntersect(a, dir, next, PointF(c[i1].x - next.x, c[i1].y - next.y))
                            ?: PointF(c[i1].x + n.x * d, c[i1].y + n.y * d)
                        if (!inside(p0) || !inside(p1)) return null
                        val out = c.toMutableList()
                        out[i0] = p0; out[i1] = p1
                        return out
                    }

                    detectDragGestures(
                        onDragStart = { touch ->
                            val cPts = corners.map { toScreen(it) }
                            startCorners = corners
                            total = Offset.Zero
                            snapped = false
                            // 1) sudut (prioritas), 2) garis tepi di sepanjang sisinya
                            var hit = cPts.indexOfFirst { hypot(it.x - touch.x, it.y - touch.y) < 60f }
                            if (hit == -1) {
                                var best = 56f
                                for (e in 0 until 4) {
                                    val dd = distToSegment(touch, cPts[e], cPts[(e + 1) % 4])
                                    if (dd < best) { best = dd; hit = 4 + e }
                                }
                            }
                            activeHandle = hit
                        },
                        onDragEnd = { activeHandle = -1 },
                        onDragCancel = { activeHandle = -1 },
                        onDrag = { change, dragAmount ->
                            if (activeHandle == -1) return@detectDragGestures
                            change.consume()
                            total += dragAmount
                            val dx = total.x / scale
                            val dy = total.y / scale

                            if (activeHandle in 0..3) {
                                val s0 = startCorners[activeHandle]
                                val updated = startCorners.toMutableList()
                                updated[activeHandle] = clampBitmap(s0.x + dx, s0.y + dy)
                                corners = updated
                                onCornersChanged(updated)
                                return@detectDragGestures
                            }

                            val e = activeHandle - 4
                            val c = startCorners
                            val a = c[e]; val b = c[(e + 1) % 4]
                            val len = hypot(b.x - a.x, b.y - a.y)
                            if (len < 1f) return@detectDragGestures
                            // normal sisi (menunjuk keluar-masuk), hanya komponen ini yang dipakai
                            var n = PointF(-(b.y - a.y) / len, (b.x - a.x) / len)
                            val cx = c.sumOf { it.x.toDouble() }.toFloat() / 4f
                            val cy = c.sumOf { it.y.toDouble() }.toFloat() / 4f
                            if (n.x * (a.x - cx) + n.y * (a.y - cy) < 0f) n = PointF(-n.x, -n.y)

                            val raw = dx * n.x + dy * n.y
                            // magnet ke tepi kertas: tarik sebentar, lepas bila ditarik cukup jauh
                            val radius = 22f * density / scale
                            var target = raw
                            val hit = edgeMap.findEdge(a, b, n.x, n.y, raw, radius)
                            if (hit != null) target = hit
                            if ((hit != null) != snapped) {
                                snapped = hit != null
                                if (snapped) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }

                            // jika keluar gambar, kecilkan geseran sampai muat
                            var d = target
                            var res = moveEdge(e, d, n)
                            var tries = 0
                            while (res == null && tries < 10) { d *= 0.7f; res = moveEdge(e, d, n); tries++ }
                            if (res != null) { corners = res; onCornersChanged(res) }
                        }
                    )
                }
        ) {
            if (corners.size != 4) return@Canvas
            val cPts = corners.map { toScreen(it) }
            val ePts = listOf(
                (cPts[0] + cPts[1]) / 2f,
                (cPts[1] + cPts[2]) / 2f,
                (cPts[2] + cPts[3]) / 2f,
                (cPts[3] + cPts[0]) / 2f
            )

            val path = Path().apply {
                moveTo(cPts[0].x, cPts[0].y)
                lineTo(cPts[1].x, cPts[1].y)
                lineTo(cPts[2].x, cPts[2].y)
                lineTo(cPts[3].x, cPts[3].y)
                close()
            }
            drawPath(path, color = Color(0xFF00E5FF), style = Stroke(width = 5f))

            cPts.forEach { pt ->
                drawCircle(Color(0xFF00E5FF), radius = 22f, center = pt)
                drawCircle(Color.White, radius = 14f, center = pt)
            }

            ePts.forEachIndexed { i, pt ->
                val on = activeHandle == 4 + i
                drawCircle(if (on) Color(0xFF00E676) else Color(0xFFFFAB00), radius = 18f, center = pt)
                drawCircle(Color.White, radius = 10f, center = pt)
            }
        }
    }
}
