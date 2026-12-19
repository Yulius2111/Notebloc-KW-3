package com.kataklik.notebloc

import android.graphics.Bitmap
import android.graphics.PointF
import org.opencv.android.Utils
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Pemindaian GLOBAL satu kali per gambar: cari garis lurus panjang (tepi kertas, bayangan tepi,
 * tepi gambar) dan titik potongnya. Saat menggeser, crop view hanya membandingkan posisi dengan
 * daftar ini (murah), jadi geseran tetap lancar dan hanya "tertahan" saat mendekati garis.
 */
private class Seg(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val len: Float)

object PaperLines {
    /** Garis tak hingga: titik (px,py) + arah satuan (dx,dy), koordinat bitmap asli. */
    class Line(val px: Float, val py: Float, val dx: Float, val dy: Float)

    class Result(val lines: List<Line>, val corners: List<PointF>)

    val EMPTY = Result(emptyList(), emptyList())

    fun detect(bitmap: Bitmap): Result {
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        val lines = ArrayList<Line>()
        // tepi gambar selalu jadi target magnet
        lines += Line(0f, 0f, 1f, 0f); lines += Line(0f, h, 1f, 0f)
        lines += Line(0f, 0f, 0f, 1f); lines += Line(w, 0f, 0f, 1f)

        try {
            scoped {
                val src = mat(); Utils.bitmapToMat(bitmap, src)
                val sc = min(1.0, 640.0 / max(src.width(), src.height()))
                val small = mat(); Imgproc.resize(src, small, Size(), sc, sc, Imgproc.INTER_AREA)
                val gray = mat(); Imgproc.cvtColor(small, gray, Imgproc.COLOR_RGBA2GRAY)
                // blur cukup kuat agar teks hilang, tepi kertas tetap
                Imgproc.GaussianBlur(gray, gray, Size(9.0, 9.0), 0.0)
                val edges = mat(); Imgproc.Canny(gray, edges, 25.0, 80.0)

                val minLen = 0.3 * max(small.width(), small.height())
                val seg = mat()
                Imgproc.HoughLinesP(edges, seg, 1.0, Math.PI / 180.0, 60, minLen, 10.0)

                val segs = ArrayList<Seg>()
                for (i in 0 until seg.rows()) {
                    val v = seg.get(i, 0) ?: continue
                    val x1 = (v[0] / sc).toFloat(); val y1 = (v[1] / sc).toFloat()
                    val x2 = (v[2] / sc).toFloat(); val y2 = (v[3] / sc).toFloat()
                    segs += Seg(x1, y1, x2, y2, hypot(x2 - x1, y2 - y1))
                }
                segs.sortByDescending { it.len }
                val dupDist = (8.0 / sc).toFloat()
                for (s in segs) {
                    if (lines.size >= 40) break
                    val dx = (s.x2 - s.x1) / s.len; val dy = (s.y2 - s.y1) / s.len
                    val dup = lines.any { l ->
                        abs(dx * l.dy - dy * l.dx) < 0.05f &&
                            abs((s.x1 - l.px) * l.dy - (s.y1 - l.py) * l.dx) < dupDist
                    }
                    if (!dup) lines += Line(s.x1, s.y1, dx, dy)
                }
            }
        } catch (_: Throwable) {
            // OpenCV belum siap / gagal: tetap pakai tepi gambar saja
        }

        val pts = ArrayList<PointF>()
        for (i in lines.indices) for (j in i + 1 until lines.size) {
            val a = lines[i]; val b = lines[j]
            val den = a.dx * b.dy - a.dy * b.dx
            if (abs(den) < 0.5f) continue                     // hanya yang cukup tegak lurus
            val t = ((b.px - a.px) * b.dy - (b.py - a.py) * b.dx) / den
            val x = a.px + a.dx * t; val y = a.py + a.dy * t
            if (x < -w * 0.01f || y < -h * 0.01f || x > w * 1.01f || y > h * 1.01f) continue
            pts += PointF(x.coerceIn(0f, w), y.coerceIn(0f, h))
        }
        return Result(lines, pts)
    }
}
