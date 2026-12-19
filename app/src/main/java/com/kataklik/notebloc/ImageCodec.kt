package com.kataklik.notebloc

import android.graphics.Bitmap
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.File

/** Format hasil gambar halaman. Bawaan: JPG. */
enum class OutFormat(val label: String, val ext: String, val lossy: Boolean) {
    JPG("JPG", "jpg", true),
    PNG("PNG", "png", false),
    WEBP("WebP", "webp", true);

    /** Kualitas awal yang masuk akal per format. */
    val defaultQuality: Int get() = when (this) { JPG -> 88; PNG -> 100; WEBP -> 80 }
}

object ImageCodec {

    @Suppress("DEPRECATION")
    fun encode(b: Bitmap, f: OutFormat, quality: Int): ByteArray {
        val q = quality.coerceIn(1, 100)
        val bos = ByteArrayOutputStream(1 shl 18)
        when (f) {
            OutFormat.JPG -> b.compress(Bitmap.CompressFormat.JPEG, q, bos)
            OutFormat.PNG -> b.compress(Bitmap.CompressFormat.PNG, 100, bos)
            OutFormat.WEBP -> {
                if (Build.VERSION.SDK_INT >= 30) {
                    // 100 = lossless; selain itu lossy
                    if (q >= 100) b.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 100, bos)
                    else b.compress(Bitmap.CompressFormat.WEBP_LOSSY, q, bos)
                } else b.compress(Bitmap.CompressFormat.WEBP, q, bos)
            }
        }
        return bos.toByteArray()
    }

    /** Deteksi format dari isi berkas (nama berkas halaman selalu pNNN.jpg, isinya bisa JPG/PNG/WebP). */
    fun sniffExt(f: File): String = runCatching {
        f.inputStream().use { i ->
            val h = ByteArray(12)
            val n = i.read(h)
            when {
                n >= 3 && h[0] == 0xFF.toByte() && h[1] == 0xD8.toByte() -> "jpg"
                n >= 4 && h[0] == 0x89.toByte() && h[1] == 'P'.code.toByte() && h[2] == 'N'.code.toByte() && h[3] == 'G'.code.toByte() -> "png"
                n >= 12 && h[0] == 'R'.code.toByte() && h[1] == 'I'.code.toByte() && h[2] == 'F'.code.toByte() && h[3] == 'F'.code.toByte() &&
                    h[8] == 'W'.code.toByte() && h[9] == 'E'.code.toByte() && h[10] == 'B'.code.toByte() && h[11] == 'P'.code.toByte() -> "webp"
                else -> "jpg"
            }
        }
    }.getOrDefault("jpg")

    fun isJpeg(f: File): Boolean = sniffExt(f) == "jpg"
}
