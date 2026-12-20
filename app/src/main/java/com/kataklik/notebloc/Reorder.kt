package com.kataklik.notebloc

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Keadaan seret-dan-lepas: item yang sedang diseret (melayang di bawah jari) dan posisi jari. */
class GridDragState {
    var key by mutableStateOf<Any?>(null)
    var finger by mutableStateOf(Offset.Zero)
    var grab by mutableStateOf(Offset.Zero)
    val active: Boolean get() = key != null
}

/** Pindahkan [a] ke posisi [b] (item lain bergeser). */
fun <T> moveItem(list: List<T>, a: T, b: T): List<T> {
    val m = list.toMutableList()
    val i = m.indexOf(a)
    val j = m.indexOf(b)
    if (i < 0 || j < 0 || i == j) return list
    m.removeAt(i)
    m.add(j, a)
    return m
}

/** Pasang pada item: bila sedang diseret, item melayang mengikuti jari (di atas item lain, sedikit membesar). */
fun Modifier.dragItem(key: Any, grid: LazyGridState, drag: GridDragState): Modifier =
    if (drag.key != key) this else this.zIndex(10f).graphicsLayer {
        val info = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }
        if (info != null) {
            translationX = drag.finger.x - drag.grab.x - info.offset.x
            translationY = drag.finger.y - drag.grab.y - info.offset.y
        }
        scaleX = 1.04f
        scaleY = 1.04f
        shadowElevation = 28f
    }

/**
 * Tahan lalu geser item di LazyVerticalGrid untuk memindahkan urutannya. Menggulir otomatis di tepi atas/bawah.
 * [onSwap] dipanggil tiap item diseret melewati item lain; [onDrop] saat jari dilepas.
 */
@Composable
fun Modifier.gridReorder(
    grid: LazyGridState, drag: GridDragState, scope: CoroutineScope, enabled: Boolean,
    canSwap: (Any, Any) -> Boolean, onSwap: (Any, Any) -> Unit, onDrop: () -> Unit
): Modifier {
    val swap by rememberUpdatedState(onSwap)
    val can by rememberUpdatedState(canSwap)
    val dropped by rememberUpdatedState(onDrop)
    return this.pointerInput(enabled) {
        if (!enabled) return@pointerInput
        val edge = 64.dp.toPx()
        fun hit(p: Offset, skip: Any?): LazyGridItemInfo? = grid.layoutInfo.visibleItemsInfo.firstOrNull {
            it.key != skip && p.x >= it.offset.x && p.x < it.offset.x + it.size.width &&
                p.y >= it.offset.y && p.y < it.offset.y + it.size.height
        }
        fun swapCheck() {
            val k = drag.key ?: return
            val t = hit(drag.finger, k) ?: return
            if (can(k, t.key)) {
                // Lazy grid menjaga item pertama yang terlihat lewat kuncinya: bila item itu ikut bergeser karena
                // swap, daftar ikut tergulir sendiri (nyendat). Posisi gulir dikunci ulang agar tidak melompat.
                val idx = grid.firstVisibleItemIndex
                val off = grid.firstVisibleItemScrollOffset
                swap(k, t.key)
                grid.requestScrollToItem(idx, off)
            }
        }
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val item = hit(down.position, null) ?: return@awaitEachGesture
            // tunggu tahan lama tanpa bergeser; bergeser/lepas sebelum itu = ketukan atau gulir biasa
            var cancelled = false
            withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis + 80) {
                while (true) {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    val ch = ev.changes.firstOrNull { it.id == down.id }
                    if (ch == null || ch.changedToUpIgnoreConsumed() ||
                        (ch.position - down.position).getDistance() > viewConfiguration.touchSlop
                    ) {
                        cancelled = true
                        return@withTimeoutOrNull
                    }
                }
            }
            if (cancelled) return@awaitEachGesture

            drag.grab = down.position - Offset(item.offset.x.toFloat(), item.offset.y.toFloat())
            drag.finger = down.position
            drag.key = item.key
            val start = down.position
            var moved = false
            val ticker = scope.launch {
                while (true) {
                    val li = grid.layoutInfo
                    val top = li.beforeContentPadding.toFloat()
                    val bottom = (li.viewportSize.height - li.afterContentPadding).toFloat()
                    val y = drag.finger.y
                    // gulir otomatis baru aktif setelah jari benar-benar menyeret (bukan sekadar menahan di dekat tepi)
                    if (!moved && (drag.finger - start).getDistance() > viewConfiguration.touchSlop * 2) moved = true
                    val dy = if (!moved) 0f else when {
                        y < top + edge -> -((top + edge - y) / edge).coerceAtMost(1f) * 24f
                        y > bottom - edge -> ((y - (bottom - edge)) / edge).coerceAtMost(1f) * 24f
                        else -> 0f
                    }
                    if (dy != 0f) grid.scrollBy(dy)
                    swapCheck()
                    delay(16)
                }
            }
            try {
                while (true) {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    ch.consume()
                    if (ch.changedToUpIgnoreConsumed()) break
                    drag.finger = ch.position
                }
            } finally {
                ticker.cancel()
                drag.key = null
                dropped()
            }
        }
    }
}
