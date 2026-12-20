package com.kataklik.notebloc

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/** Tema global. gray = true saat perangkat berperan Client: seluruh aplikasi berwarna abu-abu. */
object AppTheme {
    var gray by mutableStateOf(false)

    val accent: Color get() = if (gray) Color(0xFF6B6B6B) else Color(0xFF0096AB)
    /** Warna status bar (lebih gelap dari aksen). */
    val statusBar: Int get() = if (gray) 0xFF555555.toInt() else 0xFF00788A.toInt()
}

/** Aksen terang di layar gelap (kamera, pratinjau format). */
val ScanAccent: Color get() = if (AppTheme.gray) Color(0xFFBDBDBD) else Color(0xFF4DD0E1)

/** Warna asli folder dipakai apa adanya; di mode Client semua ikon folder tampil abu-abu (data tidak diubah). */
fun folderTint(c: Int): Color = if (AppTheme.gray) Color(0xFF8E8E8E) else Color(c)

/** Ubah warna menjadi abu-abu dengan kecerahan setara (alpha dipertahankan). */
fun grayOf(c: Color): Color {
    val l = 0.30f * c.red + 0.59f * c.green + 0.11f * c.blue
    return Color(l, l, l, c.alpha)
}

fun appColorScheme(gray: Boolean): ColorScheme =
    if (!gray) lightColorScheme(primary = Color(0xFF0096AB))
    else lightColorScheme(
        primary = Color(0xFF6B6B6B), onPrimary = Color.White,
        primaryContainer = Color(0xFFDADADA), onPrimaryContainer = Color(0xFF1B1B1B),
        secondary = Color(0xFF757575), onSecondary = Color.White,
        secondaryContainer = Color(0xFFDADADA), onSecondaryContainer = Color(0xFF1B1B1B),
        tertiary = Color(0xFF757575), onTertiary = Color.White,
        background = Color(0xFFE6E6E6), onBackground = Color(0xFF1B1B1B),
        surface = Color(0xFFEBEBEB), onSurface = Color(0xFF1B1B1B),
        surfaceVariant = Color(0xFFDADADA), onSurfaceVariant = Color(0xFF444444),
        surfaceTint = Color(0xFF6B6B6B),
        surfaceContainerLowest = Color(0xFFF2F2F2), surfaceContainerLow = Color(0xFFE9E9E9),
        surfaceContainer = Color(0xFFE4E4E4), surfaceContainerHigh = Color(0xFFDEDEDE),
        surfaceContainerHighest = Color(0xFFD8D8D8),
        outline = Color(0xFF8A8A8A), outlineVariant = Color(0xFFC4C4C4)
    )
