package com.kataklik.notebloc

import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import kotlin.math.max

/** Mirip "document enhancement" Google: normalisasi pencahayaan + CLAHE + unsharp mask. */
object DocumentEnhancer {

    /** Ukuran kernel mengikuti resolusi gambar supaya preview (kecil) dan hasil akhir (besar) tampak sama. */
    private fun oddKernel(w: Int, h: Int, divisor: Int, min: Int, maxK: Int): Int {
        val k = (max(w, h) / divisor).coerceIn(min, maxK)
        return if (k % 2 == 0) k + 1 else k
    }

    fun enhanceColor(input: Bitmap): Bitmap = scoped {
        val rgba = mat(); Utils.bitmapToMat(input, rgba)
        val bgr = mat(); Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)

        // 1. Perkiraan latar/pencahayaan: dilasi besar + median blur
        val k = oddKernel(input.width, input.height, 60, 15, 41)
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(k.toDouble(), k.toDouble())).keep()
        val bg = mat()
        Imgproc.dilate(bgr, bg, kernel)
        Imgproc.medianBlur(bg, bg, k)

        // 2. Bagi dengan latar -> bayangan jadi putih (255 * src / bg)
        val normalized = mat()
        Core.divide(bgr, bg, normalized, 255.0)

        // 3. CLAHE di kanal L (LAB)
        val lab = mat(); Imgproc.cvtColor(normalized, lab, Imgproc.COLOR_BGR2Lab)
        val channels = ArrayList<Mat>(3)
        Core.split(lab, channels)
        channels.forEach { it.keep() }
        Imgproc.createCLAHE(2.0, Size(8.0, 8.0)).apply(channels[0], channels[0])
        Core.merge(channels, lab)
        val enhanced = mat(); Imgproc.cvtColor(lab, enhanced, Imgproc.COLOR_Lab2BGR)

        // 4. Unsharp mask lembut
        val blurred = mat()
        Imgproc.GaussianBlur(enhanced, blurred, Size(0.0, 0.0), 1.5)
        Core.addWeighted(enhanced, 1.4, blurred, -0.4, 0.0, enhanced)

        val out = mat(); Imgproc.cvtColor(enhanced, out, Imgproc.COLOR_BGR2RGBA)
        out.toBitmap()
    }

    /** Hitam-putih tajam untuk struk/formulir. */
    fun enhanceBw(input: Bitmap): Bitmap = scoped {
        val rgba = mat(); Utils.bitmapToMat(input, rgba)
        val gray = mat(); Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
        Imgproc.GaussianBlur(gray, gray, Size(3.0, 3.0), 0.0)
        val block = oddKernel(input.width, input.height, 70, 21, 51)
        val bw = mat()
        Imgproc.adaptiveThreshold(
            gray, bw, 255.0, Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C, Imgproc.THRESH_BINARY, block, 15.0
        )
        val out = mat(); Imgproc.cvtColor(bw, out, Imgproc.COLOR_GRAY2RGBA)
        out.toBitmap()
    }
}
