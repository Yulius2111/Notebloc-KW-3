package com.kataklik.notebloc

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.unit.dp

/**
 * Tampilan bar (atas, bawah, judul & info halaman). Bawaan SOLID = tampilan lama.
 * Pilihan lain meniru "kaca buram": warna transparan + garis tepi + bayangan teks;
 * blur latar nyata dipakai pada strip judul/info di grid halaman (Android 12+).
 */
enum class GlassPreset(
    val label: String, private val baseColor: Color, val blurDp: Int, val border: Color, val textShadowAlpha: Float
) {
    SOLID("Solid (bawaan)", Color(0xFF0096AB), 0, Color.Transparent, 0f),
    OPT1("Kaca 1 (85%)", Color(0, 151, 167, 217), 8, Color(255, 255, 255, 64), 0.20f),
    OPT2("Kaca 2 (65%)", Color(0, 151, 167, 166), 14, Color(255, 255, 255, 89), 0.30f),
    OPT4("Kaca 4 (Ocean)", Color(0, 118, 148, 179), 16, Color(255, 255, 255, 77), 0.30f),
    OPT5("Kaca 5 (40%)", Color(0, 151, 167, 102), 20, Color(255, 255, 255, 115), 0.50f);

    /** Warna bar; otomatis abu-abu saat perangkat berperan Client. */
    val color: Color get() = if (AppTheme.gray) grayOf(baseColor) else baseColor

    val textShadow: Shadow? get() =
        if (textShadowAlpha > 0f) Shadow(Color.Black.copy(alpha = textShadowAlpha), Offset(0f, 2f), 3f) else null
}

val LocalGlass = compositionLocalOf { GlassPreset.SOLID }

/** Garis tepi tipis di bawah (bar atas) atau di atas (bar bawah) bila tema kaca aktif. */
@Composable
fun Modifier.glassEdge(top: Boolean): Modifier {
    val g = LocalGlass.current
    if (g.border == Color.Transparent) return this
    return this.drawWithContent {
        drawContent()
        val y = if (top) 0.5f else size.height - 0.5f
        drawLine(g.border, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
    }
}

/**
 * Bilah melayang di bawah (pengganti bilah biru atas): kapsul berwarna tema, tombol putih kecil di dalamnya.
 * Ukuran sengaja kecil supaya tidak menutupi isi; konten di belakangnya tetap terlihat saat tema kaca dipakai.
 */
@Composable
fun FloatingBar(modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val g = LocalGlass.current
    androidx.compose.foundation.layout.Row(
        modifier.navigationBarsPadding().padding(bottom = 8.dp)
            .shadow(6.dp, androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
            .background(g.color)
            .padding(5.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(5.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        content = content
    )
}

/** Tombol putih kecil (±30% lebih kecil dari tombol bawah lama) untuk [FloatingBar]. */
@Composable
fun BarBtn(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    androidx.compose.foundation.layout.Box(
        modifier.size(46.dp, 38.dp)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(9.dp))
            .background(Color.White)
            .clickable(onClick = onClick),
        contentAlignment = androidx.compose.ui.Alignment.Center,
        content = content
    )
}
