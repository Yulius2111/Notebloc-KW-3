package com.kataklik.notebloc

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import coil.compose.AsyncImage
import coil.request.ImageRequest
import java.io.File

private fun Context.lifecycleOwner(): LifecycleOwner? {
    var c: Context? = this
    while (c is ContextWrapper) { if (c is LifecycleOwner) return c; c = c.baseContext }
    return null
}

/**
 * Kamera dalam aplikasi (gaya Notebloc): flash (mati / otomatis / nyala), rasio 4:3 atau 16:9,
 * dan sakelar Satu foto / Banyak foto. Banyak foto: thumbnail terakhir + jumlah di kiri bawah, centang untuk selesai.
 */
@Composable
fun CameraScreen(onDone: (List<Uri>) -> Unit, onCancel: () -> Unit, onFallback: () -> Unit) {
    val ctx = LocalContext.current
    val owner = remember { ctx.lifecycleOwner() }
    val prefs = remember { ctx.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    var multi by remember { mutableStateOf(prefs.getBoolean("multi_capture", false)) }
    var flash by remember { mutableIntStateOf(ImageCapture.FLASH_MODE_OFF) }
    var wide by remember { mutableStateOf(false) }          // false = 4:3, true = 16:9
    var busy by remember { mutableStateOf(false) }
    var askDiscard by remember { mutableStateOf(false) }
    val shots = remember { mutableStateListOf<File>() }
    var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    val previewView = remember { PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FIT_CENTER } }

    fun toast(m: String) = Toast.makeText(ctx, m, Toast.LENGTH_SHORT).show()

    DisposableEffect(Unit) {
        val f = ProcessCameraProvider.getInstance(ctx)
        f.addListener({ provider = runCatching { f.get() }.getOrNull() }, ContextCompat.getMainExecutor(ctx))
        onDispose { runCatching { provider?.unbindAll() } }
    }

    val capture = remember(wide) {
        val strategy = if (wide) AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY else AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(strategy).build())
            .build()
    }
    LaunchedEffect(provider, wide) {
        val p = provider ?: return@LaunchedEffect
        val o = owner ?: run { onFallback(); return@LaunchedEffect }
        val strategy = if (wide) AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY else AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        val preview = Preview.Builder()
            .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(strategy).build())
            .build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
        val bound = runCatching {
            p.unbindAll()
            p.bindToLifecycle(o, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture)
        }
        camera = bound.getOrNull()
        if (bound.isFailure) { toast("Kamera dalam aplikasi gagal dibuka, memakai kamera bawaan"); onFallback() }
    }
    LaunchedEffect(flash, capture) { capture.flashMode = flash }

    fun discardAll() { shots.forEach { it.delete() }; shots.clear() }
    fun close() { if (shots.isNotEmpty()) askDiscard = true else onCancel() }
    BackHandler { close() }

    fun shoot() {
        if (busy) return
        busy = true
        val dir = File(ctx.cacheDir, "camera").apply { mkdirs() }
        val f = File(dir, "IMG_${System.currentTimeMillis()}.jpg")
        capture.takePicture(
            ImageCapture.OutputFileOptions.Builder(f).build(),
            ContextCompat.getMainExecutor(ctx),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    busy = false
                    if (multi) shots.add(f) else onDone(listOf(Uri.fromFile(f)))
                }
                override fun onError(exception: ImageCaptureException) {
                    busy = false
                    toast("Gagal mengambil foto")
                }
            }
        )
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF282828))) {
        // pratinjau: portrait, rasio mengikuti pilihan
        AndroidView(
            factory = { previewView },
            modifier = Modifier.align(Alignment.Center).fillMaxWidth().aspectRatio(if (wide) 9f / 16f else 3f / 4f)
        )
        // atas kanan: flash + rasio
        Row(Modifier.align(Alignment.TopEnd).padding(top = 12.dp, end = 12.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Box(
                Modifier.size(44.dp).clickable {
                    flash = when (flash) {
                        ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO
                        ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
                        else -> ImageCapture.FLASH_MODE_OFF
                    }
                },
                contentAlignment = Alignment.Center
            ) {
                LineIcon(LIco.BOLT, tint = Color.White, size = 26.dp)
                if (flash == ImageCapture.FLASH_MODE_OFF) LineIcon(LIco.SLASH, tint = Color.White, size = 26.dp)
                if (flash == ImageCapture.FLASH_MODE_AUTO) Text("A", color = Color.White, fontSize = 12.sp, modifier = Modifier.align(Alignment.BottomEnd))
            }
            Box(Modifier.size(44.dp).clickable { wide = !wide }, contentAlignment = Alignment.Center) {
                LineIcon(LIco.ASPECT, tint = Color.White, size = 28.dp)
            }
        }
        // bawah: thumbnail/jumlah, tombol rana, sakelar satu/banyak atau centang
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(bottom = 24.dp)) {
            if (multi && shots.isNotEmpty()) {
                Box(Modifier.align(Alignment.BottomStart).padding(start = 32.dp).size(72.dp).border(1.dp, Color.LightGray)) {
                    AsyncImage(
                        model = ImageRequest.Builder(ctx).data(shots.last()).memoryCacheKey("cam|${shots.last().path}").build(),
                        contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
                    )
                    Text(
                        "${shots.size}", color = Color.White, fontSize = 14.sp,
                        modifier = Modifier.align(Alignment.TopEnd).background(Color(0xFFEF5B5B)).padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }
            Box(
                Modifier.align(Alignment.BottomCenter).size(70.dp).border(4.dp, Color.White, CircleShape).padding(6.dp)
                    .clip(CircleShape).background(Color(0xFFDDDDDD)).clickable { shoot() }
            )
            if (multi && shots.isNotEmpty()) {
                Box(
                    Modifier.align(Alignment.BottomEnd).padding(end = 32.dp).size(70.dp)
                        .clickable { onDone(shots.map { Uri.fromFile(it) }) },
                    contentAlignment = Alignment.Center
                ) { LineIcon(LIco.CHECK, tint = Color.White, size = 44.dp) }
            } else {
                Column(Modifier.align(Alignment.BottomEnd).padding(end = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        LineIcon(LIco.PAGE1, tint = if (!multi) Color.White else Color.Gray, size = 26.dp)
                        LineIcon(LIco.PAGES, tint = if (multi) Color.White else Color.Gray, size = 26.dp)
                    }
                    Switch(
                        checked = multi,
                        onCheckedChange = { multi = it; prefs.edit().putBoolean("multi_capture", it).apply() },
                        colors = SwitchDefaults.colors(
                            checkedTrackColor = Teal, checkedThumbColor = Color.White, checkedBorderColor = Teal,
                            uncheckedTrackColor = Color(0xFF555555), uncheckedThumbColor = Color.White, uncheckedBorderColor = Color(0xFF555555)
                        )
                    )
                }
            }
        }
    }

    if (askDiscard) AlertDialog(
        onDismissRequest = { askDiscard = false },
        text = { Text("Buang ${shots.size} foto yang sudah diambil?") },
        confirmButton = { TextButton(onClick = { askDiscard = false; discardAll(); onCancel() }) { Text("Buang", color = DangerRed) } },
        dismissButton = { TextButton(onClick = { askDiscard = false }) { Text("Lanjut ambil foto") } }
    )
}
