package com.kataklik.notebloc

import android.graphics.Bitmap
import android.graphics.PointF
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import kotlin.math.hypot
import kotlin.math.max

enum class ScanFilter(val label: String) {
    ORIGINAL("Asli"), DOC_COLOR("Dokumen"), RECEIPT_BW("Struk"),
    MAGIC_COLOR("Magic"), GRAYSCALE("Abu-abu"), BLACK_WHITE("Hitam-Putih")
}

/** Mengumpulkan Mat sementara lalu melepas memori native-nya (penting untuk proses bulk). */
class MatScope : AutoCloseable {
    private val all = ArrayList<Mat>()
    fun mat(): Mat = Mat().also { all.add(it) }
    fun <T : Mat> T.keep(): T { all.add(this); return this }
    override fun close() { all.forEach { it.release() } }
}

inline fun <R> scoped(block: MatScope.() -> R): R {
    val s = MatScope()
    try { return s.block() } finally { s.close() }
}

internal fun Mat.toBitmap(): Bitmap {
    val out = Bitmap.createBitmap(width(), height(), Bitmap.Config.ARGB_8888)
    Utils.matToBitmap(this, out)
    return out
}

object OpenCvProcessor {

    fun init(): Boolean = OpenCVLoader.initLocal()

    /** Deteksi 4 sudut dokumen (urutan TL, TR, BR, BL). Fallback: kotak inset 10%. */
    fun detectCorners(bitmap: Bitmap): List<PointF> = scoped {
        val src = mat(); Utils.bitmapToMat(bitmap, src)
        val scale = 500.0 / max(src.width(), src.height())
        val resized = mat(); Imgproc.resize(src, resized, Size(), scale, scale)

        val gray = mat(); Imgproc.cvtColor(resized, gray, Imgproc.COLOR_RGBA2GRAY)
        Imgproc.GaussianBlur(gray, gray, Size(5.0, 5.0), 0.0)

        val edged = mat(); Imgproc.Canny(gray, edged, 75.0, 200.0)
        Imgproc.dilate(edged, edged, Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0)).keep())

        val contours = ArrayList<MatOfPoint>()
        Imgproc.findContours(edged, contours, mat(), Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)
        contours.forEach { it.keep() }
        val sorted = contours.sortedByDescending { Imgproc.contourArea(it) }

        val minArea = (resized.width() * resized.height()) * 0.15
        for (contour in sorted.take(5)) {
            if (Imgproc.contourArea(contour) < minArea) break
            val c2f = MatOfPoint2f(*contour.toArray()).keep()
            val peri = Imgproc.arcLength(c2f, true)
            val approx = MatOfPoint2f().keep()
            Imgproc.approxPolyDP(c2f, approx, 0.02 * peri, true)
            if (approx.total() == 4L) {
                val pts = approx.toArray().map { PointF((it.x / scale).toFloat(), (it.y / scale).toFloat()) }
                return@scoped sortCorners(pts)
            }
        }

        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        listOf(PointF(w * 0.1f, h * 0.1f), PointF(w * 0.9f, h * 0.1f), PointF(w * 0.9f, h * 0.9f), PointF(w * 0.1f, h * 0.9f))
    }

    private fun sortCorners(pts: List<PointF>): List<PointF> {
        val sortedSum = pts.sortedBy { it.x + it.y }
        val sortedDiff = pts.sortedBy { it.y - it.x }
        return listOf(sortedSum.first(), sortedDiff.first(), sortedSum.last(), sortedDiff.last())
    }

    fun warpPerspective(bitmap: Bitmap, corners: List<PointF>): Bitmap = scoped {
        val (tl, tr, br, bl) = corners
        val widthTop = hypot((tr.x - tl.x).toDouble(), (tr.y - tl.y).toDouble())
        val widthBottom = hypot((br.x - bl.x).toDouble(), (br.y - bl.y).toDouble())
        val maxWidth = max(widthTop, widthBottom).toInt().coerceAtLeast(1)
        val heightLeft = hypot((bl.x - tl.x).toDouble(), (bl.y - tl.y).toDouble())
        val heightRight = hypot((br.x - tr.x).toDouble(), (br.y - tr.y).toDouble())
        val maxHeight = max(heightLeft, heightRight).toInt().coerceAtLeast(1)

        val srcPts = MatOfPoint2f(
            Point(tl.x.toDouble(), tl.y.toDouble()), Point(tr.x.toDouble(), tr.y.toDouble()),
            Point(br.x.toDouble(), br.y.toDouble()), Point(bl.x.toDouble(), bl.y.toDouble())
        ).keep()
        val dstPts = MatOfPoint2f(
            Point(0.0, 0.0), Point(maxWidth - 1.0, 0.0),
            Point(maxWidth - 1.0, maxHeight - 1.0), Point(0.0, maxHeight - 1.0)
        ).keep()

        val src = mat(); Utils.bitmapToMat(bitmap, src)
        val dst = mat()
        val transform = Imgproc.getPerspectiveTransform(srcPts, dstPts).keep()
        Imgproc.warpPerspective(src, dst, transform, Size(maxWidth.toDouble(), maxHeight.toDouble()))
        dst.toBitmap()
    }

    fun applyFilter(bitmap: Bitmap, filter: ScanFilter): Bitmap {
        if (filter == ScanFilter.ORIGINAL) return bitmap
        if (filter == ScanFilter.DOC_COLOR) return DocumentEnhancer.enhanceColor(bitmap)
        if (filter == ScanFilter.RECEIPT_BW) return DocumentEnhancer.enhanceBw(bitmap)
        return scoped {
            val src = mat(); Utils.bitmapToMat(bitmap, src)
            val dst = mat()
            when (filter) {
                ScanFilter.GRAYSCALE -> {
                    val gray = mat()
                    Imgproc.cvtColor(src, gray, Imgproc.COLOR_RGBA2GRAY)
                    Imgproc.cvtColor(gray, dst, Imgproc.COLOR_GRAY2RGBA)
                }
                ScanFilter.BLACK_WHITE -> {
                    val gray = mat(); val bw = mat()
                    Imgproc.cvtColor(src, gray, Imgproc.COLOR_RGBA2GRAY)
                    Imgproc.adaptiveThreshold(
                        gray, bw, 255.0, Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C, Imgproc.THRESH_BINARY, 21, 15.0
                    )
                    Imgproc.cvtColor(bw, dst, Imgproc.COLOR_GRAY2RGBA)
                }
                ScanFilter.MAGIC_COLOR -> {
                    val rgb = mat(); val lab = mat()
                    Imgproc.cvtColor(src, rgb, Imgproc.COLOR_RGBA2RGB)
                    Imgproc.cvtColor(rgb, lab, Imgproc.COLOR_RGB2Lab)
                    val channels = ArrayList<Mat>()
                    Core.split(lab, channels)
                    channels.forEach { it.keep() }
                    val clahe = Imgproc.createCLAHE(3.0, Size(8.0, 8.0))
                    clahe.apply(channels[0], channels[0])
                    Core.merge(channels, lab)
                    Imgproc.cvtColor(lab, rgb, Imgproc.COLOR_Lab2RGB)
                    Imgproc.cvtColor(rgb, dst, Imgproc.COLOR_RGB2RGBA)
                }
                ScanFilter.ORIGINAL, ScanFilter.DOC_COLOR, ScanFilter.RECEIPT_BW -> src.copyTo(dst)
            }
            dst.toBitmap()
        }
    }
}
