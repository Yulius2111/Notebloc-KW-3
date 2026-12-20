package com.kataklik.notebloc

import android.graphics.Bitmap
import android.graphics.Canvas as NativeCanvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.ui.platform.LocalContext

enum class MarkTool(val label: String, val icon: String) {
    PEN("Pen", Ico.EDIT), DASH("Dash", Ico.DASH), HIGHLIGHT("Highlight", Ico.HIGHLIGHT), ERASER("Eraser", Ico.ERASER)
}

/** Satu goresan. Titik & lebar dinormalkan terhadap gambar (0..1; lebar = pecahan dari lebar gambar). */
class MarkStroke(val tool: MarkTool, val color: Color, val width: Float, val pts: List<Offset>)

private val PanelDark: Color get() = if (AppTheme.gray) Color(0xFF444444) else Color(0xFF00606F)

private fun widthFrac(t: MarkTool, v: Float): Float {
    val (a, b) = when (t) {
        MarkTool.PEN -> 0.002f to 0.02f
        MarkTool.DASH -> 0.003f to 0.025f
        MarkTool.HIGHLIGHT -> 0.012f to 0.06f
        MarkTool.ERASER -> 0.01f to 0.09f
    }
    return a + (b - a) * v
}

private fun nativePath(pts: List<Offset>, w: Float, h: Float): android.graphics.Path {
    val p = android.graphics.Path()
    if (pts.isEmpty()) return p
    val x0 = pts[0].x * w; val y0 = pts[0].y * h
    p.moveTo(x0, y0)
    if (pts.size == 1) { p.lineTo(x0 + 0.01f, y0); return p }
    for (i in 1 until pts.size) {
        val px = pts[i - 1].x * w; val py = pts[i - 1].y * h
        val cx = pts[i].x * w; val cy = pts[i].y * h
        p.quadTo(px, py, (px + cx) / 2f, (py + cy) / 2f)
    }
    p.lineTo(pts.last().x * w, pts.last().y * h)
    return p
}

private fun DrawScope.drawMark(s: MarkStroke) {
    val sw = s.width * size.width
    val path = nativePath(s.pts, size.width, size.height).asComposePath()
    when (s.tool) {
        MarkTool.PEN -> drawPath(path, s.color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        MarkTool.DASH -> drawPath(
            path, s.color,
            style = Stroke(
                sw, cap = StrokeCap.Round, join = StrokeJoin.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(sw * 1.2f, sw * 2.2f), 0f)
            )
        )
        MarkTool.HIGHLIGHT -> drawPath(
            path, s.color.copy(alpha = 0.5f),
            style = Stroke(sw, cap = StrokeCap.Butt, join = StrokeJoin.Round)
        )
        MarkTool.ERASER -> drawPath(
            path, Color.Black, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round),
            blendMode = BlendMode.Clear
        )
    }
}

private fun drawNative(c: NativeCanvas, s: MarkStroke, w: Float, h: Float) {
    val sw = s.width * w
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = sw
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        color = s.color.toArgb()
    }
    when (s.tool) {
        MarkTool.PEN -> {}
        MarkTool.DASH -> paint.pathEffect = DashPathEffect(floatArrayOf(sw * 1.2f, sw * 2.2f), 0f)
        MarkTool.HIGHLIGHT -> { paint.color = s.color.copy(alpha = 0.5f).toArgb(); paint.strokeCap = Paint.Cap.BUTT }
        MarkTool.ERASER -> paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }
    c.drawPath(nativePath(s.pts, w, h), paint)
}

/** Tempelkan semua goresan ke gambar (resolusi penuh). Penghapus hanya menghapus coretan, bukan gambar. */
private fun bake(base: Bitmap, strokes: List<MarkStroke>): Bitmap {
    val out = if (base.isMutable) base else base.copy(Bitmap.Config.ARGB_8888, true)
    val w = out.width.toFloat(); val h = out.height.toFloat()
    if (strokes.none { it.tool == MarkTool.ERASER }) {
        val c = NativeCanvas(out)
        strokes.forEach { drawNative(c, it, w, h) }
    } else {
        val layer = Bitmap.createBitmap(out.width, out.height, Bitmap.Config.ARGB_8888)
        val lc = NativeCanvas(layer)
        strokes.forEach { drawNative(lc, it, w, h) }
        NativeCanvas(out).drawBitmap(layer, 0f, 0f, null)
        layer.recycle()
    }
    return out
}

private val DEFAULT_SWATCHES = listOf(
    Color(0xFF4C9BFA), Color(0xFFDB3A26), Color(0xFF7ED957), Color(0xFFF2A93B),
    Color(0xFFFFF176), Color(0xFFEC4FA0), Color.White, Color.Black
)

private val PALETTE = listOf(
    0xFFF44336, 0xFFE91E63, 0xFF9C27B0, 0xFF673AB7,
    0xFF3F51B5, 0xFF2196F3, 0xFF03A9F4, 0xFF00BCD4,
    0xFF009688, 0xFF4CAF50, 0xFF8BC34A, 0xFFCDDC39,
    0xFFFFEB3B, 0xFFFFC107, 0xFFFF9800, 0xFFFF5722,
    0xFF795548, 0xFF9E9E9E, 0xFF607D8B
).map { Color(it) }

@Composable
fun MarkupScreen(vm: MainVM, doc: DocumentEntity, idx: Int, file: File?, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var bmp by remember { mutableStateOf<Bitmap?>(null) }
    var saving by remember { mutableStateOf(false) }
    var askDiscard by remember { mutableStateOf(false) }
    var showColors by remember { mutableStateOf(false) }

    LaunchedEffect(file) {
        val b = withContext(Dispatchers.IO) {
            file?.let { runCatching { BitmapUtils.loadCorrectedBitmap(ctx, Uri.fromFile(it), 4096) }.getOrNull() }
        }
        if (b == null) { onClose() } else { bmp = b }
    }

    var strokes by remember { mutableStateOf<List<MarkStroke>>(emptyList()) }
    var undo by remember { mutableStateOf<List<List<MarkStroke>>>(emptyList()) }
    var redo by remember { mutableStateOf<List<List<MarkStroke>>>(emptyList()) }
    var live by remember { mutableStateOf<List<Offset>>(emptyList()) }

    var tool by remember { mutableStateOf(MarkTool.PEN) }
    val swatches = remember { mutableStateListOf<Color>().apply { addAll(DEFAULT_SWATCHES) } }
    val colorIdx = remember {
        mutableStateMapOf(MarkTool.PEN to 0, MarkTool.DASH to 1, MarkTool.HIGHLIGHT to 4, MarkTool.ERASER to 0)
    }
    val sizeVal = remember {
        mutableStateMapOf(MarkTool.PEN to 0.12f, MarkTool.DASH to 0.25f, MarkTool.HIGHLIGHT to 0.45f, MarkTool.ERASER to 0.5f)
    }

    fun colorOf(t: MarkTool) = swatches[(colorIdx[t] ?: 0).coerceIn(0, swatches.lastIndex)]
    fun commit(n: List<MarkStroke>) { undo = undo + listOf(strokes); redo = emptyList(); strokes = n }
    fun doUndo() { if (undo.isNotEmpty()) { redo = redo + listOf(strokes); strokes = undo.last(); undo = undo.dropLast(1) } }
    fun doRedo() { if (redo.isNotEmpty()) { undo = undo + listOf(strokes); strokes = redo.last(); redo = redo.dropLast(1) } }
    fun leave() { if (strokes.isNotEmpty()) askDiscard = true else onClose() }

    val finish = rememberUpdatedState { pts: List<Offset> ->
        commit(strokes + MarkStroke(tool, colorOf(tool), widthFrac(tool, sizeVal[tool] ?: 0.3f), pts))
    }

    BackHandler { leave() }

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        // ---- bilah atas ----
        Row(
            Modifier.fillMaxWidth().background(Teal).padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { leave() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali", tint = Color.White) }
            Text("Markup", color = Color.White, fontSize = 22.sp, modifier = Modifier.weight(1f).padding(start = 8.dp))
            IconButton(onClick = { doUndo() }, enabled = undo.isNotEmpty()) {
                PathIcon(Ico.UNDO, Modifier.alpha(if (undo.isNotEmpty()) 1f else 0.4f))
            }
            IconButton(onClick = { doRedo() }, enabled = redo.isNotEmpty()) {
                PathIcon(Ico.REDO, Modifier.alpha(if (redo.isNotEmpty()) 1f else 0.4f))
            }
            IconButton(
                onClick = {
                    val b = bmp
                    if (b == null || saving) return@IconButton
                    if (strokes.isEmpty()) { onClose(); return@IconButton }
                    saving = true
                    val list = strokes
                    scope.launch {
                        val out = withContext(Dispatchers.Default) { bake(b, list) }
                        vm.replacePage(doc, idx, out) { onClose() }
                    }
                },
                enabled = !saving
            ) { PathIcon(Ico.CHECK) }
        }

        // ---- gambar + kanvas coretan ----
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
            val b = bmp
            if (b == null || saving) CircularProgressIndicator(color = Color.Cyan)
            else {
                Box(Modifier.aspectRatio(b.width.toFloat() / b.height.toFloat())) {
                    Image(
                        b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds
                    )
                    Canvas(
                        Modifier.fillMaxSize().clipToBounds()
                            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                            .pointerInput(Unit) {
                                fun norm(o: Offset) = Offset(
                                    (o.x / size.width).coerceIn(0f, 1f), (o.y / size.height).coerceIn(0f, 1f)
                                )
                                detectDragGestures(
                                    onDragStart = { live = listOf(norm(it)) },
                                    onDrag = { change, _ -> change.consume(); live = live + norm(change.position) },
                                    onDragEnd = {
                                        val pts = live; live = emptyList()
                                        if (pts.size >= 2) finish.value(pts)
                                    },
                                    onDragCancel = { live = emptyList() }
                                )
                            }
                    ) {
                        strokes.forEach { drawMark(it) }
                        if (live.size >= 2) {
                            drawMark(MarkStroke(tool, colorOf(tool), widthFrac(tool, sizeVal[tool] ?: 0.3f), live))
                        }
                    }
                }
            }
        }

        // ---- panel bawah ----
        Column(Modifier.fillMaxWidth().background(Teal).padding(bottom = 12.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp)) {
                MarkTool.entries.forEach { t ->
                    Column(
                        Modifier.weight(1f).padding(horizontal = 4.dp).clip(RoundedCornerShape(50))
                            .background(if (t == tool) PanelDark else Color.Transparent)
                            .clickable { tool = t }.padding(vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        PathIcon(t.icon)
                        Text(
                            t.label, color = Color.White, fontSize = 16.sp,
                            fontWeight = if (t == tool) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                }
            }
            if (tool != MarkTool.ERASER) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Color", color = Color.White, fontSize = 18.sp)
                    IconButton(onClick = { showColors = true }) { PathIcon(Ico.PALETTE) }
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween) {
                        swatches.forEachIndexed { i, c ->
                            val sel = colorIdx[tool] == i
                            Box(
                                Modifier.size(40.dp).clip(CircleShape).background(c).clickable { colorIdx[tool] = i },
                                contentAlignment = Alignment.Center
                            ) {
                                if (sel) Box(
                                    Modifier.size(14.dp)
                                        .border(2.5.dp, if (c.red * 0.299f + c.green * 0.587f + c.blue * 0.114f > 0.7f) Color.Black else Color.White, CircleShape)
                                )
                            }
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Size", color = Color.White, fontSize = 18.sp, modifier = Modifier.width(68.dp))
                SizeSlider(sizeVal[tool] ?: 0.3f, { sizeVal[tool] = it }, Modifier.weight(1f))
            }
            if (tool == MarkTool.ERASER) {
                Button(
                    onClick = { if (strokes.isNotEmpty()) commit(emptyList()) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).height(56.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = NoteRed),
                    shape = RoundedCornerShape(28.dp)
                ) {
                    PathIcon(Ico.DELETE)
                    Spacer(Modifier.width(10.dp))
                    Text("Clear", fontSize = 18.sp, color = Color.White)
                }
            }
        }
    }

    if (showColors) ColorDialog(
        initial = colorOf(tool),
        onPick = { c ->
            val at = swatches.indexOfFirst { it.toArgb() == c.toArgb() }
            if (at >= 0) colorIdx[tool] = at
            else {
                val slot = (colorIdx[tool] ?: 0).coerceIn(0, swatches.lastIndex)
                swatches[slot] = c
            }
            showColors = false
        },
        onClose = { showColors = false }
    )

    if (askDiscard) AlertDialog(
        onDismissRequest = { askDiscard = false },
        text = { Text("Buang coretan yang belum disimpan?") },
        confirmButton = { TextButton(onClick = { askDiscard = false; onClose() }) { Text("Buang", color = Color(0xFFDB3A26)) } },
        dismissButton = { TextButton(onClick = { askDiscard = false }) { Text("Lanjut") } }
    )
}

/** Slider ukuran: batang putih bulat, dibelah garis hitam sebagai pegangan (seperti contoh). */
@Composable
private fun SizeSlider(value: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier) {
    val cb = rememberUpdatedState(onChange)
    val thumbW = with(androidx.compose.ui.platform.LocalDensity.current) { 4.dp.toPx() }
    fun toValue(x: Float, w: Float): Float {
        val usable = (w - thumbW).coerceAtLeast(1f)
        return ((x - thumbW / 2f) / usable).coerceIn(0f, 1f)
    }
    Canvas(
        modifier.height(52.dp)
            .pointerInput(Unit) { detectTapGestures { cb.value(toValue(it.x, size.width.toFloat())) } }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ -> change.consume(); cb.value(toValue(change.position.x, size.width.toFloat())) }
            }
    ) {
        val barH = 32.dp.toPx()
        val top = (size.height - barH) / 2f
        val usable = size.width - thumbW
        val x = value * usable + thumbW / 2f
        val gap = 7.dp.toPx()
        val r = CornerRadius(barH / 2f, barH / 2f)
        val leftW = x - gap
        if (leftW > 2f) drawRoundRect(Color.White, Offset(0f, top), Size(leftW, barH), r)
        val rightX = x + gap
        if (size.width - rightX > 2f) drawRoundRect(Color.White, Offset(rightX, top), Size(size.width - rightX, barH), r)
        drawRoundRect(
            Color.Black, Offset(x - thumbW / 2f, 2.dp.toPx()), Size(thumbW, size.height - 4.dp.toPx()),
            CornerRadius(thumbW / 2f, thumbW / 2f)
        )
    }
}

@Composable
private fun ColorDialog(initial: Color, onPick: (Color) -> Unit, onClose: () -> Unit) {
    var sel by remember { mutableStateOf(initial) }
    var custom by remember { mutableStateOf(false) }
    if (custom) {
        CustomColorDialog(sel, onOk = { sel = it; onPick(it) }, onClose = { custom = false })
        return
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(0.88f), shape = RoundedCornerShape(4.dp), color = Color.White) {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 24.dp)) {
                Text("Change color", fontSize = 22.sp, color = Color.Black)
                Spacer(Modifier.height(24.dp))
                PALETTE.chunked(4).forEach { row ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        row.forEach { c ->
                            Box(
                                Modifier.size(56.dp).clip(CircleShape).background(c).clickable { sel = c },
                                contentAlignment = Alignment.Center
                            ) {
                                if (c.toArgb() == sel.toArgb()) Box(Modifier.size(20.dp).border(3.dp, Color.White, CircleShape))
                            }
                        }
                        repeat(4 - row.size) { Spacer(Modifier.size(56.dp)) }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { custom = true }, modifier = Modifier.weight(1f)) {
                        Text("CUSTOM", color = NoteRed, modifier = Modifier.fillMaxWidth())
                    }
                    TextButton(onClick = onClose) { Text("CLOSE", color = NoteRed) }
                    TextButton(onClick = { onPick(sel) }) { Text("OK", color = NoteRed) }
                }
            }
        }
    }
}

@Composable
private fun CustomColorDialog(initial: Color, onOk: (Color) -> Unit, onClose: () -> Unit) {
    var r by remember { mutableFloatStateOf(initial.red) }
    var g by remember { mutableFloatStateOf(initial.green) }
    var b by remember { mutableFloatStateOf(initial.blue) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Custom") },
        text = {
            Column {
                Box(Modifier.fillMaxWidth().height(48.dp).background(Color(r, g, b)).border(1.dp, Color.LightGray))
                Spacer(Modifier.height(8.dp))
                Slider(r, { r = it }, colors = SliderDefaults.colors(thumbColor = Color.Red, activeTrackColor = Color.Red))
                Slider(g, { g = it }, colors = SliderDefaults.colors(thumbColor = Color(0xFF2E9E3E), activeTrackColor = Color(0xFF2E9E3E)))
                Slider(b, { b = it }, colors = SliderDefaults.colors(thumbColor = Color.Blue, activeTrackColor = Color.Blue))
            }
        },
        confirmButton = { TextButton(onClick = { onOk(Color(r, g, b)) }) { Text("OK", color = NoteRed) } },
        dismissButton = { TextButton(onClick = onClose) { Text("CLOSE", color = NoteRed) } }
    )
}
