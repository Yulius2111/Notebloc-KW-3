package com.kataklik.notebloc

import android.app.Application
import android.graphics.Bitmap
import android.graphics.PointF
import android.net.Uri
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import java.io.File

enum class Phase { CROP, EDIT, REVIEW }

/**
 * Sesi scan bulk: antrean banyak gambar -> crop 8 titik -> filter -> simpan ke disk (bukan RAM)
 * -> review (urutkan/edit ulang/hapus) -> simpan sebagai satu dokumen.
 */
class ScanSession(private val app: Application, private val scope: CoroutineScope) {
    private val dir = File(app.cacheDir, "scan_session")

    var active by mutableStateOf(false)
        private set
    var phase by mutableStateOf(Phase.CROP)
        private set
    var busy by mutableStateOf(false)
        private set
    var progress by mutableStateOf<String?>(null)
        private set
    var index by mutableIntStateOf(0)
        private set
    var reEdit by mutableStateOf(false)
        private set

    val sources = mutableStateListOf<Uri>()
    val results = mutableStateListOf<File?>()

    var source by mutableStateOf<Bitmap?>(null)
        private set
    var corners by mutableStateOf<List<PointF>>(emptyList())
    var preview by mutableStateOf<Bitmap?>(null)
        private set

    // Pengaturan edit. Konsisten antar halaman dalam SATU sesi/batch, lalu kembali ke default
    // saat sesi baru dimulai (lihat resetEditSettings). "Luruskan" selalu jalan otomatis di latar.
    var filter by mutableStateOf(DEFAULT_FILTER)
    var sharpen by mutableStateOf(false)
    var brightness by mutableFloatStateOf(0f)
    var contrast by mutableFloatStateOf(1f)

    /** Format hasil halaman (bawaan JPG). Ikut konsisten selama satu sesi, lalu kembali default. */
    var outFormat by mutableStateOf(OutFormat.JPG)
    var outQuality by mutableIntStateOf(OutFormat.JPG.defaultQuality)

    /** true selama preview sedang dihitung ulang (untuk indikator live preview). */
    var previewBusy by mutableStateOf(false)
        private set

    val remaining: Int get() = (sources.size - index - 1).coerceAtLeast(0)

    private var warped: Bitmap? = null
    private var previewBase: Bitmap? = null
    private var job: Job? = null
    private var previewJob: Job? = null
    private var ticket = 0
    private var previewTicket = 0

    private fun resetEditSettings() {
        filter = DEFAULT_FILTER
        sharpen = false
        brightness = 0f
        contrast = 1f
        outFormat = OutFormat.JPG
        outQuality = OutFormat.JPG.defaultQuality
    }

    // ---------- masuk / keluar ----------

    fun start(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val first = sources.size
        if (!active) {
            dir.deleteRecursively(); dir.mkdirs()
            resetEditSettings()          // sesi baru = pengaturan kembali default
            active = true; reEdit = false
        }
        sources.addAll(uris)
        results.addAll(List<File?>(uris.size) { null })
        if (first == 0 || phase == Phase.REVIEW) {
            index = first; reEdit = false
            loadCurrent()
        }
    }

    fun discard() {
        job?.cancel(); previewJob?.cancel(); ticket++; previewTicket++
        busy = false; previewBusy = false; progress = null; active = false; reEdit = false
        resetEditSettings()
        sources.clear(); results.clear()
        source = null; warped = null; previewBase = null; preview = null
        index = 0; phase = Phase.CROP
        dir.deleteRecursively()
        File(app.cacheDir, "camera").deleteRecursively()
    }

    fun resultFiles(): List<File> = results.filterNotNull()

    private fun detect(b: Bitmap): List<PointF> = OpenCvProcessor.detectCorners(b)

    // ---------- alur per halaman ----------

    private fun work(block: suspend () -> Unit) {
        job?.cancel()
        val my = ++ticket
        busy = true
        job = scope.launch {
            try { block() } finally { if (my == ticket) busy = false }
        }
    }

    private fun loadCurrent() {
        phase = Phase.CROP
        source = null; warped = null; previewBase = null; preview = null
        val i = index
        val uri = sources[i]
        work {
            val loaded = withContext(Dispatchers.Default) {
                runCatching { BitmapUtils.loadCorrectedBitmap(app, uri) }.getOrNull()
                    ?.let { it to detect(it) }
            }
            if (loaded == null) {
                if (reEdit) nextPendingOrReview() else { removeAt(i); advance() }
            } else {
                source = loaded.first
                corners = loaded.second
            }
        }
    }

    private fun removeAt(i: Int) {
        results[i]?.delete()
        results.removeAt(i)
        sources.removeAt(i)
    }

    private fun advance() { if (index >= sources.size) nextPendingOrReview() else loadCurrent() }

    private fun nextPendingOrReview() {
        val k = results.indexOfFirst { it == null }
        if (k >= 0) { index = k; reEdit = false; loadCurrent() } else goReview()
    }

    private fun goReview() {
        job?.cancel(); previewJob?.cancel(); ticket++; previewTicket++
        busy = false; previewBusy = false; progress = null; reEdit = false
        phase = Phase.REVIEW
        source = null; warped = null; previewBase = null; preview = null
    }

    fun rotate() {
        val b = source ?: return
        work {
            val (r, c) = withContext(Dispatchers.Default) {
                val r = OpenCvExtra.rotate90(b, true)
                r to detect(r)
            }
            source = r; corners = c
        }
    }

    fun autoDetect() {
        val b = source ?: return
        work { corners = withContext(Dispatchers.Default) { detect(b) } }
    }

    fun confirmCrop() {
        val b = source ?: return
        val c = corners
        cancelPreview()
        work {
            val (w, pb, pv) = withContext(Dispatchers.Default) {
                val w = OpenCvProcessor.warpPerspective(b, c)
                val pb = OpenCvExtra.autoDeskew(BitmapUtils.scaleDown(w, 1280))
                Triple(w, pb, render(pb))
            }
            warped = w; previewBase = pb; preview = pv
            phase = Phase.EDIT
        }
    }

    private fun cancelPreview() { previewJob?.cancel(); previewTicket++; previewBusy = false }

    fun recrop() { if (phase == Phase.EDIT) { cancelPreview(); phase = Phase.CROP } }

    /** Lewati halaman ini (mode normal) atau batalkan edit ulang. */
    fun skip() {
        if (reEdit) { nextPendingOrReview(); return }
        val i = index
        removeAt(i)
        advance()
    }

    /** Filter utama + Pertajam + Terang/Kontras. Input sudah diluruskan (lihat confirmCrop / saveRendered). */
    private fun render(b: Bitmap): Bitmap {
        var r = OpenCvProcessor.applyFilter(b, filter)
        if (brightness != 0f || contrast != 1f || sharpen) {
            r = OpenCvExtra.adjustEnhance(r, brightness.toDouble(), contrast.toDouble(), sharpen)
        }
        return r
    }

    fun refreshPreview() {
        val pb = previewBase ?: return
        previewJob?.cancel()
        val my = ++previewTicket
        previewBusy = true
        previewJob = scope.launch {
            try {
                preview = withContext(Dispatchers.Default) { render(pb) }
            } finally {
                if (my == previewTicket) previewBusy = false
            }
        }
    }

    private fun saveRendered(w: Bitmap): File {
        dir.mkdirs()
        val straight = OpenCvExtra.autoDeskew(w)       // luruskan otomatis (resolusi penuh)
        val out = render(straight)
        val f = File(dir, "page_${System.nanoTime()}.${outFormat.ext}")
        f.writeBytes(ImageCodec.encode(out, outFormat, outQuality))
        if (out !== straight) out.recycle()
        if (straight !== w) straight.recycle()
        return f
    }

    /**
     * Gambar hasil akhir resolusi penuh (setelah luruskan + filter), BELUM dikompres. Dipakai dialog
     * format sebagai sisi "Asli" pada pembanding.
     */
    suspend fun renderFullForCompare(): Bitmap? {
        val w = warped ?: return null
        return withContext(Dispatchers.Default) {
            val st = OpenCvExtra.autoDeskew(w)
            val out = render(st)
            if (st !== w && st !== out) st.recycle()
            if (out === w) w.copy(Bitmap.Config.ARGB_8888, false) else out
        }
    }

    fun saveCurrent(thenAuto: Boolean = false) {
        val w = warped ?: return
        val i = index
        work {
            val f = withContext(Dispatchers.Default) { saveRendered(w) }
            results[i]?.delete()
            results[i] = f
            if (reEdit) nextPendingOrReview()
            else {
                index = i + 1
                if (index >= sources.size) nextPendingOrReview()
                else if (thenAuto) autoAll()
                else loadCurrent()
            }
        }
    }

    /** Proses semua sisa gambar otomatis: deteksi sudut + crop + pengaturan filter saat ini. */
    private fun autoAll() {
        job?.cancel()
        val my = ++ticket
        busy = true
        job = scope.launch {
            try {
                var i = index
                while (i < sources.size) {
                    progress = "Memproses ${i + 1}/${sources.size}"
                    val idx = i
                    val uri = sources[idx]
                    val f = withContext(Dispatchers.Default) {
                        val bmp = runCatching { BitmapUtils.loadCorrectedBitmap(app, uri) }.getOrNull()
                            ?: return@withContext null
                        val w = OpenCvProcessor.warpPerspective(bmp, detect(bmp))
                        bmp.recycle()
                        saveRendered(w).also { w.recycle() }
                    }
                    if (f != null) { results[idx]?.delete(); results[idx] = f; i++ } else removeAt(idx)
                }
                progress = null
                nextPendingOrReview()
            } finally {
                if (my == ticket) { busy = false; progress = null }
            }
        }
    }

    /** Hentikan proses otomatis, lanjut manual dari halaman pertama yang belum selesai. */
    fun cancelAuto() {
        job?.cancel(); ticket++
        busy = false; progress = null
        if (sources.isEmpty()) discard() else nextPendingOrReview()
    }

    // ---------- review ----------

    fun editPage(i: Int) {
        if (busy || i !in sources.indices) return
        reEdit = true
        index = i
        loadCurrent()
    }

    fun removePage(i: Int) {
        if (i !in sources.indices) return
        removeAt(i)
        if (sources.isEmpty()) discard()
    }

    fun movePage(i: Int, delta: Int) {
        val j = i + delta
        if (i !in results.indices || j !in results.indices) return
        val r = results[i]; results[i] = results[j]; results[j] = r
        val s = sources[i]; sources[i] = sources[j]; sources[j] = s
    }

    private companion object {
        val DEFAULT_FILTER = ScanFilter.ORIGINAL
    }
}
