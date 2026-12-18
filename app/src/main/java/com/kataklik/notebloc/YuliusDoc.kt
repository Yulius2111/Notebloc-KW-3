package com.kataklik.notebloc

import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Filter utama "YuliusDoc" (setara Asli / Magic / Abu-abu): kertas jadi putih bersih, tinta (hitam,
 * pensil tipis, pulpen berwarna, stabilo) tetap terbaca. Dipakai untuk live preview DAN hasil simpan,
 * jadi semua parameter relatif terhadap resolusi (preview 1280 px == hasil penuh 12 MP).
 *
 * MANDIRI: file ini tidak memakai kelas/fungsi proyek lain (hanya android + OpenCV). Helper memori
 * dan konversi bitmap ada di bawah (private). Satu-satunya pintu masuk: [YuliusDoc.apply].
 * Aman: bila terjadi error/OOM, [apply] mengembalikan gambar masukan apa adanya (tidak crash).
 *
 * Pipeline (semua di 8-bit agar hemat memori untuk foto 12 MP):
 *  1. Estimasi pencahayaan di salinan kecil (480 px): closing (hapus tinta) -> median -> isi area
 *     "bukan kertas" (blok gelap, foto, stabilo) dari kertas di sekitarnya -> blur halus -> upscale.
 *  2. Bagi gambar dengan latar tsb per kanal (bayangan & warna kertas hilang).
 *  3. CLAHE ringan di kanal L (LAB) + kurva nada (titik putih, midtone digelapkan).
 *  4. Masker tinta = adaptiveThreshold ∪ piksel gelap ∪ piksel jenuh warna; bintik < N px dibuang;
 *     masker di-dilasi + blur lalu dipakai mencampur hasil dengan putih murni (butiran kertas & garis
 *     bayangan sisa ikut hilang, goresan tipis tidak putus).
 *  5. Unsharp mask ringan.
 */
object YuliusDoc {

    // Hasil sweep parameter di research/yuliusdoc_prototype.py
    private const val BG_WORK = 480.0          // sisi terpanjang salinan untuk estimasi latar
    private const val BG_CLOSE = 9.0           // ukuran closing (px di salinan kecil) > tebal goresan
    private const val NON_PAPER_RATIO = 0.62   // latar < 62% kertas sekitar => bukan kertas
    private const val NON_PAPER_CHROMA = 0.22  // jenuh warna > median + 0.22 => bukan kertas
    private const val CLAHE_CLIP = 1.5
    private const val BLACK_POINT = 12.0
    private const val WHITE_POINT = 236.0
    private const val GAMMA = 1.35
    private const val ADAPTIVE_C = 14.0
    private const val DARK_LEVEL = 185.0
    private const val SAT_MIN = 70.0
    private const val VAL_MIN = 60.0

    /** Pintu masuk tunggal. Mengembalikan [input] bila pemrosesan gagal. */
    fun apply(input: Bitmap): Bitmap = try {
        process(input)
    } catch (e: Exception) {
        input
    } catch (e: OutOfMemoryError) {
        input
    }

    private fun process(input: Bitmap): Bitmap = scoped {
        val w = input.width
        val h = input.height

        val rgba = mat(); Utils.bitmapToMat(input, rgba)
        val bgr = mat(); Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)
        rgba.release()

        // 1-2. normalisasi pencahayaan
        val bg = estimateBackground(bgr)
        val norm = mat(); Core.divide(bgr, bg, norm, 255.0)
        bgr.release(); bg.release()

        // 3. CLAHE ringan di L + kurva nada
        val lab = mat(); Imgproc.cvtColor(norm, lab, Imgproc.COLOR_BGR2Lab)
        norm.release()
        val labCh = ArrayList<Mat>(3)
        Core.split(lab, labCh); labCh.forEach { it.keep() }
        Imgproc.createCLAHE(CLAHE_CLIP, Size(8.0, 8.0)).apply(labCh[0], labCh[0])
        Core.merge(labCh, lab)
        val toned = mat(); Imgproc.cvtColor(lab, toned, Imgproc.COLOR_Lab2BGR)
        lab.release(); labCh.forEach { it.release() }

        val lut = Mat(1, 256, CvType.CV_8U).keep()
        lut.put(0, 0, ByteArray(256) { i ->
            val t = ((i - BLACK_POINT) / (WHITE_POINT - BLACK_POINT)).coerceIn(0.0, 1.0)
            (t.pow(GAMMA) * 255.0).roundToInt().toByte()
        })
        val levels = mat(); Core.LUT(toned, lut, levels)

        // 4. masker tinta
        val gray = mat(); Imgproc.cvtColor(toned, gray, Imgproc.COLOR_BGR2GRAY)
        Imgproc.GaussianBlur(gray, gray, Size(3.0, 3.0), 0.0)

        var block = (max(w, h) / 40).coerceIn(15, 61)
        if (block % 2 == 0) block++
        val adaptive = mat()
        Imgproc.adaptiveThreshold(
            gray, adaptive, 255.0, Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C,
            Imgproc.THRESH_BINARY_INV, block, ADAPTIVE_C
        )
        val dark = mat(); Imgproc.threshold(gray, dark, DARK_LEVEL - 1.0, 255.0, Imgproc.THRESH_BINARY_INV)

        val hsv = mat(); Imgproc.cvtColor(toned, hsv, Imgproc.COLOR_BGR2HSV)
        toned.release()
        val hsvCh = ArrayList<Mat>(3)
        Core.split(hsv, hsvCh); hsvCh.forEach { it.keep() }
        val saturated = mat(); Core.compare(hsvCh[1], Scalar(SAT_MIN), saturated, Core.CMP_GT)
        val bright = mat(); Core.compare(hsvCh[2], Scalar(VAL_MIN), bright, Core.CMP_GT)
        Core.bitwise_and(saturated, bright, saturated)
        hsv.release(); hsvCh.forEach { it.release() }

        val mask = mat()
        Core.bitwise_or(adaptive, dark, mask)
        Core.bitwise_or(mask, saturated, mask)

        removeSpecks(mask, max(3, (w.toLong() * h / 600_000L).toInt()))

        val dilateKernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(3.0, 3.0)).keep()
        Imgproc.dilate(mask, mask, dilateKernel)
        val alpha = mat(); Imgproc.GaussianBlur(mask, alpha, Size(3.0, 3.0), 0.0)
        val alpha3 = mat(); Core.merge(listOf(alpha, alpha, alpha), alpha3)

        // hasil = levels * alpha + putih * (1 - alpha)
        val inked = mat(); Core.multiply(levels, alpha3, inked, 1.0 / 255.0)
        val whiteBack = mat(); Core.bitwise_not(alpha3, whiteBack)
        val out = mat(); Core.add(inked, whiteBack, out)

        // 5. unsharp mask ringan (sigma ikut resolusi)
        val sigma = (1.2 * max(w, h) / 1280.0).coerceIn(0.8, 3.5)
        val blurred = mat(); Imgproc.GaussianBlur(out, blurred, Size(0.0, 0.0), sigma)
        Core.addWeighted(out, 1.35, blurred, -0.35, 0.0, out)

        val result = mat(); Imgproc.cvtColor(out, result, Imgproc.COLOR_BGR2RGBA)
        result.toBitmap()
    }

    /** Peta pencahayaan kertas (8UC3, ukuran sama dengan [bgr]). */
    private fun MatScope.estimateBackground(bgr: Mat): Mat {
        val w = bgr.width()
        val h = bgr.height()
        val k = BG_WORK / max(w, h).toDouble()
        val small = mat()
        if (k < 1.0) Imgproc.resize(bgr, small, Size(), k, k, Imgproc.INTER_AREA) else bgr.copyTo(small)

        // tinta hilang karena lebih tipis dari kernel closing
        val closeKernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(BG_CLOSE, BG_CLOSE)).keep()
        val closed = mat()
        Imgproc.morphologyEx(small, closed, Imgproc.MORPH_CLOSE, closeKernel)
        Imgproc.medianBlur(closed, closed, 3)
        val bgf = mat(); closed.convertTo(bgf, CvType.CV_32F)
        val sw = bgf.width()
        val sh = bgf.height()

        // ---- deteksi area "bukan kertas": jauh lebih gelap dari kertas sekitar, atau warna jenuh (stabilo)
        val gray = mat(); Imgproc.cvtColor(bgf, gray, Imgproc.COLOR_BGR2GRAY)
        val ch = ArrayList<Mat>(3)
        Core.split(bgf, ch); ch.forEach { it.keep() }
        val mx = mat(); val mn = mat()
        Core.max(ch[0], ch[1], mx); Core.max(mx, ch[2], mx)
        Core.min(ch[0], ch[1], mn); Core.min(mn, ch[2], mn)
        val spread = mat(); Core.subtract(mx, mn, spread)
        Core.max(mx, Scalar(1.0), mx)
        val chroma = mat(); Core.divide(spread, mx, chroma)
        val colored = mat()
        Core.compare(chroma, Scalar(median(chroma) + NON_PAPER_CHROMA), colored, Core.CMP_GT)

        var r = (0.18 * max(sw, sh)).toInt().coerceAtLeast(21)
        if (r % 2 == 0) r++
        val refKernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(r.toDouble(), r.toDouble())).keep()
        val ref = mat(); Imgproc.dilate(gray, ref, refKernel)
        Imgproc.GaussianBlur(ref, ref, Size(0.0, 0.0), r / 6.0)
        val refLimit = mat(); ref.convertTo(refLimit, -1, NON_PAPER_RATIO, 0.0)
        val tooDark = mat(); Core.compare(gray, refLimit, tooDark, Core.CMP_LT)

        val nonPaper = mat(); Core.bitwise_or(tooDark, colored, nonPaper)
        val paper8 = mat(); Core.bitwise_not(nonPaper, paper8)
        Imgproc.erode(paper8, paper8, mat())

        var estimate = bgf
        if (Core.countNonZero(paper8) < sw * sh) {
            // isi area non-kertas dengan rata-rata berbobot kertas di sekitarnya (3 skala, kecil -> besar)
            val paperF = mat(); paper8.convertTo(paperF, CvType.CV_32F, 1.0 / 255.0)
            val paper3 = mat(); Core.merge(listOf(paperF, paperF, paperF), paper3)
            val masked = mat(); Core.multiply(bgf, paper3, masked)
            val filled = mat(); bgf.copyTo(filled)
            val done = mat(); paper8.copyTo(done)
            for (s in doubleArrayOf(6.0, 18.0, 54.0)) {
                val num = mat(); Imgproc.GaussianBlur(masked, num, Size(0.0, 0.0), s)
                val den = mat(); Imgproc.GaussianBlur(paperF, den, Size(0.0, 0.0), s)
                val usable = mat(); Core.compare(den, Scalar(0.02), usable, Core.CMP_GT)
                val notDone = mat(); Core.bitwise_not(done, notDone)
                Core.bitwise_and(usable, notDone, usable)
                Core.max(den, Scalar(1e-4), den)
                val den3 = mat(); Core.merge(listOf(den, den, den), den3)
                val candidate = mat(); Core.divide(num, den3, candidate)
                candidate.copyTo(filled, usable)
                Core.bitwise_or(done, usable, done)
            }
            estimate = filled
        }

        val smooth = mat(); Imgproc.GaussianBlur(estimate, smooth, Size(0.0, 0.0), 1.0)
        val bg8 = mat(); smooth.convertTo(bg8, CvType.CV_8U)

        // lantai pengaman: bayangan tidak mungkin < 35% tingkat kertas
        val planes = ArrayList<Mat>(3)
        Core.split(bg8, planes); planes.forEach { it.keep() }
        for (p in planes) {
            Core.max(p, Scalar(max(1.0, 0.35 * percentile8(p, 0.95))), p)
        }
        Core.merge(planes, bg8)

        val full = mat()
        if (k < 1.0) Imgproc.resize(bg8, full, Size(w.toDouble(), h.toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR)
        else bg8.copyTo(full)
        return full
    }

    /** Hapus komponen masker yang lebih kecil dari [minArea] piksel (butiran kertas). Per strip agar hemat RAM. */
    private fun MatScope.removeSpecks(mask: Mat, minArea: Int) {
        val labels = mat(); val stats = mat(); val centroids = mat()
        val n = Imgproc.connectedComponentsWithStats(mask, labels, stats, centroids, 8, CvType.CV_32S)
        if (n <= 1) return
        val st = IntArray(n * 5)
        stats.get(0, 0, st)
        val small = BooleanArray(n)
        var any = false
        for (i in 1 until n) {
            if (st[i * 5 + Imgproc.CC_STAT_AREA] < minArea) { small[i] = true; any = true }
        }
        if (!any) return

        val w = mask.cols()
        val h = mask.rows()
        val strip = 128
        var y = 0
        while (y < h) {
            val rows = min(strip, h - y)
            val len = rows * w
            val lab = IntArray(len); val px = ByteArray(len)
            labels.get(y, 0, lab)
            mask.get(y, 0, px)
            var changed = false
            for (i in 0 until len) {
                if (px[i].toInt() != 0 && small[lab[i]]) { px[i] = 0; changed = true }
            }
            if (changed) mask.put(y, 0, px)
            y += rows
        }
        labels.release(); stats.release()
    }

    private fun median(m: Mat): Double {
        val n = m.total().toInt()
        val a = FloatArray(n)
        m.get(0, 0, a)
        a.sort()
        return a[n / 2].toDouble()
    }

    private fun percentile8(m: Mat, p: Double): Int {
        val n = m.total().toInt()
        val b = ByteArray(n)
        m.get(0, 0, b)
        val hist = IntArray(256)
        for (v in b) hist[v.toInt() and 0xFF]++
        val target = (n * p).toInt()
        var acc = 0
        for (i in 0..255) {
            acc += hist[i]
            if (acc > target) return i
        }
        return 255
    }

    // ---------- helper privat (sengaja tidak memakai MatScope/scoped milik file lain) ----------

    /** Mengumpulkan Mat sementara lalu melepas memori native-nya saat selesai. */
    private class MatScope : AutoCloseable {
        private val all = ArrayList<Mat>()
        fun mat(): Mat = Mat().also { all.add(it) }
        fun <T : Mat> T.keep(): T { all.add(this); return this }
        override fun close() { all.forEach { it.release() } }
    }

    private inline fun <R> scoped(block: MatScope.() -> R): R {
        val s = MatScope()
        try { return s.block() } finally { s.close() }
    }

    private fun Mat.toBitmap(): Bitmap {
        val out = Bitmap.createBitmap(width(), height(), Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(this, out)
        return out
    }
}
