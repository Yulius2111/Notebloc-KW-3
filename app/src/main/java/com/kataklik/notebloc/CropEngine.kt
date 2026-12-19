package com.kataklik.notebloc

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PointF
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import me.pqpo.smartcropperlib.SmartCropper
import me.pqpo.smartcropperlib.view.CropImageView

/** Tiga mode mesin crop. OWN = default (semua punya kita). */
enum class CropEngine(val key: String, val label: String, val desc: String) {
    OWN("own", "Punya kita (default)", "Deteksi OpenCV kita + tampilan 8 titik, magnet, kaca pembesar kita"),
    HYBRID("hybrid", "Mesin SmartCropper + tampilan kita", "Sudut awal dideteksi SmartCropper; tampilan 8 titik tetap punya kita"),
    FULL("full", "SmartCropper penuh", "Deteksi dan tampilan crop sepenuhnya bawaan SmartCropper");

    companion object {
        fun from(k: String?): CropEngine = values().firstOrNull { it.key == k } ?: OWN
    }
}

object AppSettings {
    private fun p(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
    fun cropEngine(c: Context): CropEngine = CropEngine.from(p(c).getString("crop_engine", null))
    fun setCropEngine(c: Context, e: CropEngine) { p(c).edit().putString("crop_engine", e.key).apply() }
}

object SmartCropperBridge {
    /** Deteksi 4 sudut (TL, TR, BR, BL) dengan SmartCropper; null jika gagal/tidak menemukan. */
    fun detect(b: Bitmap): List<PointF>? = runCatching {
        val sc = minOf(1f, 1000f / maxOf(b.width, b.height))
        val small = if (sc < 1f) Bitmap.createScaledBitmap(
            b, (b.width * sc).toInt().coerceAtLeast(1), (b.height * sc).toInt().coerceAtLeast(1), true
        ) else b
        val pts = try { SmartCropper.scan(small) } finally { if (small !== b) small.recycle() }
        if (pts == null || pts.size != 4 || pts.all { it.x == 0 && it.y == 0 }) null
        else pts.map { PointF(it.x / sc, it.y / sc) }
    }.getOrNull()

    /** Deteksi sesuai mode: OWN = OpenCV kita; lainnya = SmartCropper, jatuh ke OpenCV kita jika gagal. */
    fun detectFor(ctx: Context, b: Bitmap): List<PointF> =
        if (AppSettings.cropEngine(ctx) == CropEngine.OWN) OpenCvProcessor.detectCorners(b)
        else detect(b) ?: OpenCvProcessor.detectCorners(b)
}

/** Mode FULL: tampilan crop bawaan SmartCropper. Titik hasil diambil lewat CropImageView.getCropPoints(). */
@Composable
fun SmartCropFull(bmp: Bitmap, onView: (CropImageView) -> Unit, modifier: Modifier) {
    AndroidView(
        factory = { ctx -> CropImageView(ctx).also { it.tag = bmp; it.setImageToCrop(bmp); onView(it) } },
        update = { v ->
            if (v.tag !== bmp) { v.tag = bmp; v.setImageToCrop(bmp) }
            onView(v)
        },
        modifier = modifier
    )
}
