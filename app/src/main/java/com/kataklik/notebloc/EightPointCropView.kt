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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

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
    // Pindai global SEKALI di latar; selama menggeser hanya membandingkan dengan hasilnya.
    val snapData by produceState(PaperLines.EMPTY, bitmap) {
        value = withContext(Dispatchers.Default) { PaperLines.detect(bitmap) }
    }
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current.density
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    var corners by remember(initialCorners) { mutableStateOf(initialCorners) }
    var activeHandle by remember { mutableIntStateOf(-1) }
    // kaca pembesar: titik fokus (koordinat bitmap) dan sisi tampil
    var loupeFocus by remember { mutableStateOf<PointF?>(null) }
    var loupeAtRight by remember { mutableStateOf(true) }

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
                    var startCorners: List<PointF> = emptyList()
                    var total = Offset.Zero
                    var snapLine: PaperLines.Line? = null     // garis yang sedang "menahan"
                    var snapPt: PointF? = null                // titik potong yang sedang "menahan"

                    fun updateLoupe(focus: PointF) {
                        loupeFocus = focus
                        val sx = focus.x * scale + offsetX
                        // jari di kiri -> kaca di kanan atas, dan sebaliknya
                        loupeAtRight = sx < viewSize.width / 2f
                    }

                    /** Garis baru (titik lp, arah ld) untuk sisi e; sudut = potongan dgn sisi tetangga. */
                    fun moveEdge(e: Int, lp: PointF, ld: PointF): List<PointF>? {
                        val c = startCorners
                        val i0 = e; val i1 = (e + 1) % 4
                        val prev = c[(e + 3) % 4]; val next = c[(e + 2) % 4]
                        val p0 = lineIntersect(lp, ld, prev, PointF(c[i0].x - prev.x, c[i0].y - prev.y)) ?: return null
                        val p1 = lineIntersect(lp, ld, next, PointF(c[i1].x - next.x, c[i1].y - next.y)) ?: return null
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
                            snapLine = null; snapPt = null
                            var hit = cPts.indexOfFirst { hypot(it.x - touch.x, it.y - touch.y) < 30f * density }
                            if (hit == -1) {
                                var best = 26f * density
                                for (e in 0 until 4) {
                                    val dd = distToSegment(touch, cPts[e], cPts[(e + 1) % 4])
                                    if (dd < best) { best = dd; hit = 4 + e }
                                }
                            }
                            activeHandle = hit
                            if (hit in 0..3) updateLoupe(corners[hit])
                            else if (hit >= 4) {
                                val a = corners[hit - 4]; val b = corners[(hit - 3) % 4]
                                updateLoupe(PointF((a.x + b.x) / 2f, (a.y + b.y) / 2f))
                            }
                        },
                        onDragEnd = { activeHandle = -1; loupeFocus = null },
                        onDragCancel = { activeHandle = -1; loupeFocus = null },
                        onDrag = { change, dragAmount ->
                            if (activeHandle == -1) return@detectDragGestures
                            change.consume()
                            total += dragAmount
                            val dx = total.x / scale
                            val dy = total.y / scale
                            val cap = 12f * density / scale      // mulai menempel
                            val rel = 22f * density / scale      // baru lepas bila ditarik sejauh ini

                            // ---------- sudut: bebas, menempel ke titik potong garis kertas ----------
                            if (activeHandle in 0..3) {
                                val s0 = startCorners[activeHandle]
                                val tx = s0.x + dx; val ty = s0.y + dy
                                var chosen: PointF? = null
                                val held = snapPt
                                if (held != null && hypot(held.x - tx, held.y - ty) < rel) chosen = held
                                if (chosen == null) {
                                    var bd = cap
                                    for (p in snapData.corners) {
                                        val dd = hypot(p.x - tx, p.y - ty)
                                        if (dd < bd) { bd = dd; chosen = p }
                                    }
                                }
                                if (chosen != null && chosen !== held) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                snapPt = chosen
                                val c = chosen
                                val np = if (c != null) PointF(c.x, c.y) else clampBitmap(tx, ty)
                                val updated = startCorners.toMutableList()
                                updated[activeHandle] = np
                                corners = updated
                                onCornersChanged(updated)
                                updateLoupe(np)
                                return@detectDragGestures
                            }

                            // ---------- garis tepi: tetap lurus, menempel ke tepi kertas ----------
                            val e = activeHandle - 4
                            val c0 = startCorners
                            val a = c0[e]; val b = c0[(e + 1) % 4]
                            val len = hypot(b.x - a.x, b.y - a.y)
                            if (len < 1f) return@detectDragGestures
                            val ex = (b.x - a.x) / len; val ey = (b.y - a.y) / len
                            var n = PointF(-ey, ex)
                            val cx = c0.sumOf { it.x.toDouble() }.toFloat() / 4f
                            val cy = c0.sumOf { it.y.toDouble() }.toFloat() / 4f
                            if (n.x * (a.x - cx) + n.y * (a.y - cy) < 0f) n = PointF(-n.x, -n.y)
                            val raw = dx * n.x + dy * n.y
                            val mx = (a.x + b.x) / 2f; val my = (a.y + b.y) / 2f

                            // offset sepanjang normal agar sisi menempel di garis L (null bila tak sejajar)
                            fun offsetFor(l: PaperLines.Line): Float? {
                                if (abs(ex * l.dy - ey * l.dx) > 0.14f) return null     // maks ~8 derajat
                                val den = n.x * l.dy - n.y * l.dx
                                if (abs(den) < 0.5f) return null
                                return ((l.px - mx) * l.dy - (l.py - my) * l.dx) / den
                            }

                            var chosen: PaperLines.Line? = null
                            val held = snapLine
                            if (held != null) {
                                val o = offsetFor(held)
                                if (o != null && abs(o - raw) < rel) chosen = held
                            }
                            if (chosen == null) {
                                var bd = cap
                                for (l in snapData.lines) {
                                    val o = offsetFor(l) ?: continue
                                    if (abs(o - raw) < bd) { bd = abs(o - raw); chosen = l }
                                }
                            }

                            var res: List<PointF>? = null
                            val ch = chosen
                            if (ch != null) {
                                // sisi dipasang tepat di atas garis kertas (ikut miring bila kertas miring)
                                res = moveEdge(e, PointF(ch.px, ch.py), PointF(ch.dx, ch.dy))
                            }
                            if (res == null) {
                                chosen = null
                                var d = raw
                                var tries = 0
                                val dir = PointF(b.x - a.x, b.y - a.y)
                                while (res == null && tries < 10) {
                                    res = moveEdge(e, PointF(a.x + n.x * d, a.y + n.y * d), dir)
                                    if (res == null) d *= 0.7f
                                    tries++
                                }
                            }
                            if (chosen != null && chosen !== held) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            snapLine = chosen
                            if (res != null) {
                                corners = res
                                onCornersChanged(res)
                                val p = res[e]; val q = res[(e + 1) % 4]
                                updateLoupe(PointF((p.x + q.x) / 2f, (p.y + q.y) / 2f))
                            }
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

            // Di luar kotak digelapkan, di dalam kotak tetap warna asli.
            val dim = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(offsetX, offsetY, offsetX + bitmap.width * scale, offsetY + bitmap.height * scale))
                moveTo(cPts[0].x, cPts[0].y)
                lineTo(cPts[1].x, cPts[1].y)
                lineTo(cPts[2].x, cPts[2].y)
                lineTo(cPts[3].x, cPts[3].y)
                close()
            }
            drawPath(dim, Color(0x99000000))
            drawPath(path, Color(0xFFFF6D00), style = Stroke(width = 2.5.dp.toPx()))

            // Pegangan berbentuk cincin: tengahnya hampir bening sehingga gambar di bawahnya tetap terlihat.
            fun ring(pt: Offset, r: Float, c: Color) {
                drawCircle(Color(0x40FFFFFF), radius = r, center = pt)
                drawCircle(c, radius = r, center = pt, style = Stroke(width = 2.5.dp.toPx()))
            }
            val rc = 20.dp.toPx()
            val re = 16.dp.toPx()
            val cyan = Color(0xFF4DE8F0)
            val green = Color(0xFF00E676)
            cPts.forEachIndexed { i, pt -> ring(pt, rc, if (activeHandle == i) green else cyan) }
            ePts.forEachIndexed { i, pt -> ring(pt, re, if (activeHandle == 4 + i) green else cyan) }

            // ---------- kaca pembesar ----------
            val f = loupeFocus
            if (f != null) {
                val r = 62.dp.toPx()
                val margin = 12.dp.toPx()
                val lcx = if (loupeAtRight) size.width - r - margin else r + margin
                val lcy = r + margin
                val k = scale * 2.5f                      // piksel bitmap -> piksel kaca
                val circle = Path().apply { addOval(Rect(Offset(lcx, lcy), r)) }
                clipPath(circle) {
                    drawRect(Color.Black, topLeft = Offset(lcx - r, lcy - r), size = androidx.compose.ui.geometry.Size(2 * r, 2 * r))
                    val half = r / k
                    val sx0 = max(0f, f.x - half); val sy0 = max(0f, f.y - half)
                    val sx1 = min(bitmap.width.toFloat(), f.x + half); val sy1 = min(bitmap.height.toFloat(), f.y + half)
                    val ix0 = floor(sx0).toInt(); val iy0 = floor(sy0).toInt()
                    val iw = ceil(sx1).toInt() - ix0; val ih = ceil(sy1).toInt() - iy0
                    if (iw > 0 && ih > 0) {
                        drawImage(
                            imageBitmap,
                            srcOffset = IntOffset(ix0, iy0), srcSize = IntSize(iw, ih),
                            dstOffset = IntOffset((lcx + (ix0 - f.x) * k).roundToInt(), (lcy + (iy0 - f.y) * k).roundToInt()),
                            dstSize = IntSize((iw * k).roundToInt(), (ih * k).roundToInt()),
                            filterQuality = FilterQuality.Low
                        )
                    }
                    fun lp(p: PointF) = Offset(lcx + (p.x - f.x) * k, lcy + (p.y - f.y) * k)
                    val q = Path().apply {
                        val l0 = lp(corners[0]); moveTo(l0.x, l0.y)
                        for (i in 1..3) { val l = lp(corners[i]); lineTo(l.x, l.y) }
                        close()
                    }
                    drawPath(q, Color(0xFF00E5FF), style = Stroke(width = 3f))
                    val green = Color(0xFF2E7D32)
                    drawLine(green, Offset(lcx - r, lcy), Offset(lcx + r, lcy), strokeWidth = 2f)
                    drawLine(green, Offset(lcx, lcy - r), Offset(lcx, lcy + r), strokeWidth = 2f)
                }
                drawCircle(Color(0xFFDDDDDD), radius = r, center = Offset(lcx, lcy), style = Stroke(width = 6f))
            }
        }
    }
}
