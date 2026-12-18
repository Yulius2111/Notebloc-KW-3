package com.kataklik.notebloc

import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.max

object OpenCvExtra {

    fun rotate90(bitmap: Bitmap, clockwise: Boolean = true): Bitmap = scoped {
        val src = mat(); Utils.bitmapToMat(bitmap, src)
        val dst = mat()
        Core.rotate(src, dst, if (clockwise) Core.ROTATE_90_CLOCKWISE else Core.ROTATE_90_COUNTERCLOCKWISE)
        dst.toBitmap()
    }

    /** Luruskan teks miring (±0.5° s/d 15°). Sudut dihitung di salinan kecil agar hemat memori. */
    fun autoDeskew(bitmap: Bitmap): Bitmap = scoped {
        val src = mat(); Utils.bitmapToMat(bitmap, src)

        val small = mat()
        val k = 800.0 / max(src.width(), src.height())
        if (k < 1.0) Imgproc.resize(src, small, Size(), k, k) else src.copyTo(small)

        val gray = mat(); Imgproc.cvtColor(small, gray, Imgproc.COLOR_RGBA2GRAY)
        Core.bitwise_not(gray, gray)
        val thresh = mat()
        Imgproc.threshold(gray, thresh, 0.0, 255.0, Imgproc.THRESH_BINARY or Imgproc.THRESH_OTSU)

        val points = MatOfPoint().keep()
        Core.findNonZero(thresh, points)
        if (points.empty()) return@scoped bitmap

        val box = Imgproc.minAreaRect(MatOfPoint2f(*points.toArray()).keep())
        var angle = box.angle
        // OpenCV >= 4.5 memberi sudut di (0, 90]; versi lama (-90, 0]. Normalkan ke (-45, 45].
        if (angle > 45.0) angle -= 90.0 else if (angle < -45.0) angle += 90.0
        if (abs(angle) < 0.5 || abs(angle) > 15.0) return@scoped bitmap

        val center = Point(src.width() / 2.0, src.height() / 2.0)
        val rot = Imgproc.getRotationMatrix2D(center, angle, 1.0).keep()
        val dst = mat()
        Imgproc.warpAffine(src, dst, rot, src.size(), Imgproc.INTER_CUBIC, Core.BORDER_REPLICATE)
        dst.toBitmap()
    }

    fun removeShadows(bitmap: Bitmap): Bitmap = scoped {
        val src = mat(); Utils.bitmapToMat(bitmap, src)
        val rgb = mat(); Imgproc.cvtColor(src, rgb, Imgproc.COLOR_RGBA2RGB)

        val planes = ArrayList<Mat>()
        Core.split(rgb, planes)
        planes.forEach { it.keep() }
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(15.0, 15.0)).keep()

        val result = ArrayList<Mat>()
        for (plane in planes) {
            val dilated = mat(); val bg = mat(); val diff = mat()
            Imgproc.dilate(plane, dilated, kernel)
            Imgproc.medianBlur(dilated, bg, 21)
            Core.absdiff(plane, bg, diff)
            Core.bitwise_not(diff, diff)
            Core.normalize(diff, diff, 0.0, 255.0, Core.NORM_MINMAX)
            result.add(diff)
        }
        val merged = mat(); Core.merge(result, merged)
        val dst = mat(); Imgproc.cvtColor(merged, dst, Imgproc.COLOR_RGB2RGBA)
        dst.toBitmap()
    }

    /** brightness: -100..100, contrast: 0.5..2.0. Dikerjakan di RGB agar alpha tidak ikut berubah. */
    fun adjustEnhance(
        bitmap: Bitmap,
        brightness: Double = 0.0,
        contrast: Double = 1.0,
        sharpen: Boolean = false
    ): Bitmap = scoped {
        val src = mat(); Utils.bitmapToMat(bitmap, src)
        val rgb = mat(); Imgproc.cvtColor(src, rgb, Imgproc.COLOR_RGBA2RGB)
        val adj = mat()
        rgb.convertTo(adj, -1, contrast, brightness)

        val out = if (sharpen) {
            val kernel = Mat(3, 3, CvType.CV_32F).keep()
            kernel.put(0, 0, floatArrayOf(0f, -1f, 0f, -1f, 5f, -1f, 0f, -1f, 0f))
            val sharp = mat()
            Imgproc.filter2D(adj, sharp, -1, kernel)
            sharp
        } else adj

        val dst = mat(); Imgproc.cvtColor(out, dst, Imgproc.COLOR_RGB2RGBA)
        dst.toBitmap()
    }
}
