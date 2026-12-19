package com.kataklik.notebloc

import android.content.Context

/**
 * Mesin SmartCropper sudah DIBUANG. Deteksi sudut sekarang hanya OpenCvProcessor.detectCorners
 * dan tampilan crop = EightPointCropView (semua punya kita).
 *
 * Berkas ini sengaja tetap ada (workflow GitHub menimpa tanpa menghapus berkas lama).
 */
object AppSettings {
    /** Teks versi untuk ditampilkan di menu, mis. "0.8 (8)". */
    @Suppress("DEPRECATION")
    fun versionText(c: Context): String = runCatching {
        val i = c.packageManager.getPackageInfo(c.packageName, 0)
        "${i.versionName} (${i.versionCode})"
    }.getOrDefault("?")
}
