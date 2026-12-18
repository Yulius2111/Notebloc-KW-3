package com.kataklik.notebloc

import android.graphics.Bitmap
import android.graphics.PointF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import kotlin.math.hypot
import kotlin.math.min

@Composable
fun EightPointCropView(
    bitmap: Bitmap,
    initialCorners: List<PointF>,
    onCornersChanged: (List<PointF>) -> Unit,
    modifier: Modifier = Modifier
) {
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    var corners by remember(initialCorners) { mutableStateOf(initialCorners) }
    var activeHandle by remember { mutableIntStateOf(-1) }

    val scale = remember(viewSize, bitmap) {
        if (viewSize.width == 0 || viewSize.height == 0) 1f
        else min(viewSize.width.toFloat() / bitmap.width, viewSize.height.toFloat() / bitmap.height)
    }
    val offsetX = (viewSize.width - bitmap.width * scale) / 2f
    val offsetY = (viewSize.height - bitmap.height * scale) / 2f

    fun toScreen(pt: PointF) = Offset(pt.x * scale + offsetX, pt.y * scale + offsetY)

    fun clampBitmap(x: Float, y: Float) = PointF(
        x.coerceIn(0f, bitmap.width.toFloat()),
        y.coerceIn(0f, bitmap.height.toFloat())
    )

    Box(modifier = modifier.onSizeChanged { viewSize = it }) {
        Image(
            bitmap = imageBitmap,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        )

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(scale, offsetX, offsetY) {
                    detectDragGestures(
                        onDragStart = { touch ->
                            val cPts = corners.map { toScreen(it) }
                            val ePts = listOf(
                                (cPts[0] + cPts[1]) / 2f,
                                (cPts[1] + cPts[2]) / 2f,
                                (cPts[2] + cPts[3]) / 2f,
                                (cPts[3] + cPts[0]) / 2f
                            )
                            val allHandles = cPts + ePts
                            activeHandle = allHandles.indexOfFirst {
                                hypot(it.x - touch.x, it.y - touch.y) < 70f
                            }
                        },
                        onDragEnd = { activeHandle = -1 },
                        onDragCancel = { activeHandle = -1 },
                        onDrag = { change, dragAmount ->
                            if (activeHandle == -1) return@detectDragGestures
                            change.consume()
                            val dx = dragAmount.x / scale
                            val dy = dragAmount.y / scale
                            val updated = corners.toMutableList()

                            fun shift(idx: Int) {
                                updated[idx] = clampBitmap(updated[idx].x + dx, updated[idx].y + dy)
                            }

                            when (activeHandle) {
                                in 0..3 -> shift(activeHandle)
                                4 -> { shift(0); shift(1) }
                                5 -> { shift(1); shift(2) }
                                6 -> { shift(2); shift(3) }
                                7 -> { shift(3); shift(0) }
                            }
                            corners = updated
                            onCornersChanged(updated)
                        }
                    )
                }
        ) {
            if (corners.size != 4) return@Canvas
            val cPts = corners.map { toScreen(it) }
            val ePts = listOf(
                (cPts[0] + cPts[1]) / 2f,
                (cPts[1] + cPts[2]) / 2f,
                (cPts[2] + cPts[3]) / 2f,
                (cPts[3] + cPts[0]) / 2f
            )

            val path = Path().apply {
                moveTo(cPts[0].x, cPts[0].y)
                lineTo(cPts[1].x, cPts[1].y)
                lineTo(cPts[2].x, cPts[2].y)
                lineTo(cPts[3].x, cPts[3].y)
                close()
            }
            drawPath(path, color = Color(0xFF00E5FF), style = Stroke(width = 5f))

            cPts.forEach { pt ->
                drawCircle(Color(0xFF00E5FF), radius = 22f, center = pt)
                drawCircle(Color.White, radius = 14f, center = pt)
            }

            ePts.forEach { pt ->
                drawCircle(Color(0xFFFFAB00), radius = 18f, center = pt)
                drawCircle(Color.White, radius = 10f, center = pt)
            }
        }
    }
}
