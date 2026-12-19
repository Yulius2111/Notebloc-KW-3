package com.kataklik.notebloc

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File

/**
 * OCR offline dengan ML Kit (model Latin ter-bundle, jalan tanpa internet): Inggris, Indonesia, dan bahasa beraksara Latin lain.
 * Pakai satu instance per layar, lalu panggil [close] saat layar ditutup supaya recognizer dilepas.
 */
class OcrHelper : Closeable {
    private var recognizer: TextRecognizer? = null

    private fun client(): TextRecognizer =
        recognizer ?: TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also { recognizer = it }

    /** Teks polos hasil OCR (baris dipisah \n). Hasil kosong = tidak ada teks. */
    suspend fun recognize(bitmap: Bitmap): Result<String> = runCatching {
        client().process(InputImage.fromBitmap(bitmap, 0)).await().text.trim()
    }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }

    /** Muat gambar dari [uri] (perkecil ke [maxDim], koreksi rotasi EXIF) lalu OCR. */
    suspend fun recognize(ctx: Context, uri: Uri, maxDim: Int = 3000): Result<String> {
        val bmp = withContext(Dispatchers.IO) {
            runCatching { BitmapUtils.loadCorrectedBitmap(ctx, uri, maxDim) }.getOrNull()
        } ?: return Result.failure(IllegalStateException("Gambar tidak bisa dibaca"))
        return try { recognize(bmp) } finally { bmp.recycle() }
    }

    suspend fun recognize(ctx: Context, file: File, maxDim: Int = 3000): Result<String> =
        recognize(ctx, Uri.fromFile(file), maxDim)

    override fun close() {
        recognizer?.close()
        recognizer = null
    }
}
