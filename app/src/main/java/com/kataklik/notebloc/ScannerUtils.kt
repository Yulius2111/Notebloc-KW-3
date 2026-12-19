package com.kataklik.notebloc

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.Locale
import kotlin.math.max

object BitmapUtils {

    /** Muat gambar (content:// atau file://), perkecil ke maxDim, dan koreksi rotasi EXIF. */
    fun loadCorrectedBitmap(context: Context, uri: Uri, maxDim: Int = 2048): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        if (opts.outWidth <= 0) return null

        var sample = 1
        while (opts.outWidth / sample > maxDim || opts.outHeight / sample > maxDim) sample *= 2

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return null

        val orientation = runCatching {
            context.contentResolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (degrees == 0f) return raw
        val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(degrees) }, true)
        if (rotated !== raw) raw.recycle()
        return rotated
    }

    fun scaleDown(b: Bitmap, maxDim: Int): Bitmap {
        val m = max(b.width, b.height)
        if (m <= maxDim) return b
        val s = maxDim.toFloat() / m
        return Bitmap.createScaledBitmap(b, (b.width * s).toInt().coerceAtLeast(1), (b.height * s).toInt().coerceAtLeast(1), true)
    }
}

object DocumentExporter {

    fun saveJpeg(file: File, bitmap: Bitmap, quality: Int = 85): File {
        FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out) }
        return file
    }

    /**
     * PDF A4 (595x842 pt, otomatis landscape untuk halaman lebar). Penulis PDF sendiri: JPEG halaman
     * disisipkan apa adanya (DCTDecode) tanpa decode, jadi hemat memori untuk puluhan/ratusan halaman
     * dan kualitas tidak turun.
     */
    /** Decode PNG/WebP lalu simpan sebagai JPEG q95 di atas latar putih (transparansi diratakan). */
    private fun reencodeJpeg(f: File): ByteArray {
        val src = BitmapFactory.decodeFile(f.path) ?: return ByteArray(0)
        val flat = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(flat)
        cv.drawColor(android.graphics.Color.WHITE)
        cv.drawBitmap(src, 0f, 0f, null)
        src.recycle()
        val bos = java.io.ByteArrayOutputStream(1 shl 18)
        flat.compress(Bitmap.CompressFormat.JPEG, 95, bos)
        flat.recycle()
        return bos.toByteArray()
    }

    fun exportToPdf(files: List<File>, out: OutputStream) {
        val n = files.size
        val off = LongArray(3 + 3 * n)          // indeks = nomor objek
        var pos = 0L
        val o = out.buffered()
        fun w(b: ByteArray) { o.write(b); pos += b.size }
        fun w(s: String) { w(s.toByteArray(Charsets.ISO_8859_1)) }

        w("%PDF-1.4\n")
        w(byteArrayOf('%'.code.toByte(), 0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), '\n'.code.toByte()))
        off[1] = pos
        w("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
        off[2] = pos
        val kids = (0 until n).joinToString(" ") { "${3 + 3 * it} 0 R" }
        w("2 0 obj\n<< /Type /Pages /Kids [$kids] /Count $n >>\nendobj\n")

        files.forEachIndexed { k, f ->
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, opts)
            val iw = opts.outWidth.coerceAtLeast(1)
            val ih = opts.outHeight.coerceAtLeast(1)
            val land = iw > ih
            val pw = if (land) 842 else 595
            val ph = if (land) 595 else 842
            val sc = minOf(pw.toFloat() / iw, ph.toFloat() / ih)
            val dw = iw * sc
            val dh = ih * sc
            val content = String.format(Locale.US, "q %.2f 0 0 %.2f %.2f %.2f cm /Im0 Do Q", dw, dh, (pw - dw) / 2, (ph - dh) / 2)
                .toByteArray(Charsets.ISO_8859_1)

            // JPEG disisipkan apa adanya; PNG/WebP diubah dulu ke JPEG (PDF dasar hanya mengenal DCT)
            val conv: ByteArray? = if (ImageCodec.isJpeg(f)) null else reencodeJpeg(f)
            val dataLen = conv?.size?.toLong() ?: f.length()

            val pageN = 3 + 3 * k
            val contN = pageN + 1
            val imgN = pageN + 2
            off[pageN] = pos
            w("$pageN 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $pw $ph] /Resources << /XObject << /Im0 $imgN 0 R >> >> /Contents $contN 0 R >>\nendobj\n")
            off[contN] = pos
            w("$contN 0 obj\n<< /Length ${content.size} >>\nstream\n")
            w(content)
            w("\nendstream\nendobj\n")
            off[imgN] = pos
            w("$imgN 0 obj\n<< /Type /XObject /Subtype /Image /Width $iw /Height $ih /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length $dataLen >>\nstream\n")
            if (conv != null) { o.write(conv); pos += conv.size } else f.inputStream().use { i ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val r = i.read(buf)
                    if (r < 0) break
                    o.write(buf, 0, r)
                    pos += r
                }
            }
            w("\nendstream\nendobj\n")
        }

        val xref = pos
        w("xref\n0 ${off.size}\n")
        w("0000000000 65535 f \n")
        for (i in 1 until off.size) w(String.format(Locale.US, "%010d 00000 n \n", off[i]))
        w("trailer\n<< /Size ${off.size} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        o.flush()
    }
}
