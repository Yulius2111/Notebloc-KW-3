package com.kataklik.notebloc

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Ikon garis (gaya outline) buatan sendiri, kotak 24x24, tebal garis 2. Tanpa paket material-icons-extended. */
object LIco {
    const val FOLDER_PLUS = "M3,5 L9,5 L11,8 L21,8 L21,19 L3,19 Z M12,11 L12,16 M9.5,13.5 L14.5,13.5"
    const val SORT_BARS = "M4,6 L20,6 M4,12 L15,12 M4,18 L10,18"
    const val CALENDAR = "M4,6 L20,6 L20,20 L4,20 Z M4,10.5 L20,10.5 M8,3 L8,7 M16,3 L16,7"
    const val UPDOWN = "M12,4 L12,20 M8,8 L12,4 L16,8 M8,16 L12,20 L16,16"
    const val GRID = "M4,4 L10,4 L10,10 L4,10 Z M14,4 L20,4 L20,10 L14,10 Z M4,14 L10,14 L10,20 L4,20 Z M14,14 L20,14 L20,20 L14,20 Z"
    const val LIST = "M8,6 L20,6 M8,12 L20,12 M8,18 L20,18 M4,6 L4.01,6 M4,12 L4.01,12 M4,18 L4.01,18"
    const val CLOUD_UP = "M7,19 L17,19 Q21,19 21,15 Q21,11.5 17,11 Q16,6 12,6 Q8,6 7,11 Q3,11.5 3,15 Q3,19 7,19 Z M12,16 L12,10.5 M9.5,13 L12,10.5 L14.5,13"
    const val CLOUD_DOWN = "M7,19 L17,19 Q21,19 21,15 Q21,11.5 17,11 Q16,6 12,6 Q8,6 7,11 Q3,11.5 3,15 Q3,19 7,19 Z M12,10.5 L12,16 M9.5,13.5 L12,16 L14.5,13.5"
    const val TRASH = "M4,7 L20,7 M9,7 L9,4 L15,4 L15,7 M6,7 L7,20 L17,20 L18,7 M10,11 L10,16 M14,11 L14,16"
    const val IMPORT = "M12,4 L12,15 M7.5,10.5 L12,15 L16.5,10.5 M4,19 L20,19"
    const val EXPORT = "M12,15 L12,4 M7.5,8.5 L12,4 L16.5,8.5 M4,19 L20,19"
    const val SLIDERS = "M4,8 L20,8 M4,16 L20,16 M9,5 L9,11 M15,13 L15,19"
    const val USER = "M12,4 Q15,4 15,7.5 Q15,11 12,11 Q9,11 9,7.5 Q9,4 12,4 Z M5,20 Q5,14 12,14 Q19,14 19,20 Z"
    const val PENCIL = "M4,20 L4,16 L16,4 L20,8 L8,20 Z M13,7 L17,11"
    const val MOVE = "M3,5 L9,5 L11,8 L21,8 L21,19 L3,19 Z M8.5,13.5 L15.5,13.5 M13,11 L15.5,13.5 L13,16"
    const val IMAGE = "M4,5 L20,5 L20,19 L4,19 Z M4,16 L9,11 L13,15 L16,12 L20,16 M15.5,9 L15.51,9"
    const val MIC = "M12,3 Q15,3 15,6 L15,11 Q15,14 12,14 Q9,14 9,11 L9,6 Q9,3 12,3 Z M6,11 Q6,17 12,17 Q18,17 18,11 M12,17 L12,21 M9,21 L15,21"
    const val KEYBOARD = "M3,6 L21,6 L21,18 L3,18 Z M6.5,10 L6.51,10 M10,10 L10.01,10 M14,10 L14.01,10 M17.5,10 L17.51,10 M7.5,14 L16.5,14"
    const val BOLT = "M13,3 L6,13 L11,13 L10,21 L18,10 L13,10 Z"
    const val SLASH = "M4,4 L20,20"
    const val ASPECT = "M4,9 L4,4 L9,4 M15,4 L20,4 L20,9 M20,15 L20,20 L15,20 M9,20 L4,20 L4,15"
    const val PAGE1 = "M6,3 L14,3 L18,7 L18,21 L6,21 Z M14,3 L14,7 L18,7"
    const val PAGES = "M9,3 L16,3 L20,7 L20,19 L9,19 Z M16,3 L16,7 L20,7 M6,7 L6,22 L16,22"
    const val CHECK = "M5,12.5 L10,17.5 L19,7"
    const val DROP = "M12,3 L6.5,11 Q4.5,16 8.5,19.5 Q12,22 15.5,19.5 Q19.5,16 17.5,11 Z"
}

val DangerRed = Color(0xFFDB3A26)

@Composable
fun LineIcon(data: String, modifier: Modifier = Modifier, tint: Color = Color.Unspecified, size: Dp = 22.dp) {
    val c = if (tint == Color.Unspecified) MaterialTheme.colorScheme.onSurfaceVariant else tint
    val path = remember(data) {
        runCatching { androidx.core.graphics.PathParser.createPathFromPathData(data)?.asComposePath() }.getOrNull()
    }
    Canvas(modifier.size(size)) {
        val sc = this.size.width / 24f
        if (path != null) withTransform({ scale(sc, sc, Offset.Zero) }) {
            drawPath(path, c, style = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** Baris menu titik-tiga: ikon di kiri + teks, seragam di semua menu. */
@Composable
fun MenuRow(icon: String, label: String, danger: Boolean = false, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label, fontSize = 15.sp, color = if (danger) DangerRed else Color.Unspecified) },
        leadingIcon = { LineIcon(icon, tint = if (danger) DangerRed else Color.Unspecified) },
        onClick = onClick
    )
}

@Composable
fun MenuDivider() {
    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
}

/** Baris menu samping (drawer): ikon + teks. */
@Composable
fun DrawerRow(icon: String, label: String, danger: Boolean = false, dim: Boolean = false, onClick: () -> Unit) {
    val col = when { danger -> DangerRed; dim -> Color.Gray; else -> Color.Unspecified }
    NavigationDrawerItem(
        label = { Text(label, fontSize = 15.sp, color = col) },
        icon = { LineIcon(icon, tint = if (danger || dim) col else Color.Unspecified) },
        selected = false, onClick = onClick,
        modifier = Modifier.padding(horizontal = 12.dp)
    )
}

/** Ikon untuk menu item (folder/dokumen) berdasarkan labelnya. */
fun iconForAction(label: String): String = when (label) {
    "Ganti nama" -> LIco.PENCIL
    "Ubah warna" -> LIco.DROP
    "Pindahkan" -> LIco.MOVE
    "Hapus" -> LIco.TRASH
    "Ganti thumbnail" -> LIco.IMAGE
    else -> LIco.LIST
}
