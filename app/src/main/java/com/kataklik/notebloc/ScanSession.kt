package com.kataklik.notebloc

import android.app.Application
import android.graphics.Bitmap
import android.graphics.PointF
import android.net.Uri
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import java.io.File

enum class Phase { CROP, EDIT, DONE }

/** Hasil crop satu halaman: berapa kali diputar 90° dan sudutnya (pada gambar yang sudah diputar). */
private data class Crop(val turns: Int, val corners: List<PointF>)

/**
 * Sesi scan bulk dalam dua tahap: (1) crop 8 titik SEMUA gambar, (2) filter satu per satu,
 * hasil disimpan ke disk (bukan RAM), lalu langsung menjadi satu dokumen.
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
    val sources = mutableStateListOf<Uri>()
    val results = mutableStateListOf<File?>()

    private val crops = mutableListOf<Crop?>()
    private var turns = 0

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
        if (uris.isEmpty() || active) return
        dir.deleteRecursively(); dir.mkdirs()
        resetEditSettings()          // sesi baru = pengaturan kembali default
        active = true
        sources.addAll(uris)
        results.addAll(List<File?>(uris.size) { null })
        crops.addAll(List<Crop?>(uris.size) { null })
        nextStep()
    }

    fun discard() {
        job?.cancel(); previewJob?.cancel(); ticket++; previewTicket++
        busy = false; previewBusy = false; progress = null; active = false
        resetEditSettings()
        sources.clear(); results.clear(); crops.clear()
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

    private fun load(uri: Uri, turns: Int): Bitmap? = runCatching {
        var b = BitmapUtils.loadCorrectedBitmap(app, uri)!!
        repeat(turns) { b = OpenCvExtra.rotate90(b, true) }
        b
    }.getOrNull()

    private fun clearPage() {
        cancelPreview()
        source = null; warped = null; previewBase = null; preview = null
    }

    /** Tahap 1: layar crop halaman i (crop sebelumnya dipakai lagi bila ada). */
    private fun loadCrop(i: Int) {
        index = i
        phase = Phase.CROP
        clearPage()
        val uri = sources[i]
        val saved = crops[i]
        work {
            val loaded = withContext(Dispatchers.Default) {
                load(uri, saved?.turns ?: 0)?.let { it to (saved?.corners ?: detect(it)) }
            }
            if (loaded == null) {
                removeAt(i); nextStep()
            } else {
                turns = saved?.turns ?: 0
                source = loaded.first
                corners = loaded.second
            }
        }
    }

    /** Tahap 2: layar filter halaman i, memakai crop dari tahap 1. */
    private fun loadEdit(i: Int) {
        index = i
        phase = Phase.EDIT
        clearPage()
        val uri = sources[i]
        val crop = crops[i]!!
        work {
            val loaded = withContext(Dispatchers.Default) {
                load(uri, crop.turns)?.let {
                    val w = OpenCvProcessor.warpPerspective(it, crop.corners)
                    val pb = OpenCvExtra.autoDeskew(BitmapUtils.scaleDown(w, 1280))
                    Triple(w, pb, render(pb))
                }
            }
            if (loaded == null) {
                removeAt(i); nextStep()
            } else {
                warped = loaded.first; previewBase = loaded.second; preview = loaded.third
            }
        }
    }

    private fun removeAt(i: Int) {
        results[i]?.delete()
        results.removeAt(i)
        sources.removeAt(i)
        crops.removeAt(i)
    }

    /** Crop dulu semua halaman, baru filter satu per satu, lalu selesai (langsung disimpan). */
    private fun nextStep() {
        if (sources.isEmpty()) { discard(); return }
        val toCrop = crops.indexOfFirst { it == null }
        if (toCrop >= 0) { loadCrop(toCrop); return }
        val toEdit = results.indexOfFirst { it == null }
        if (toEdit >= 0) { loadEdit(toEdit); return }
        phase = Phase.DONE
        clearPage()
    }

    fun rotate() {
        val b = source ?: return
        work {
            val (r, c) = withContext(Dispatchers.Default) {
                val r = OpenCvExtra.rotate90(b, true)
                r to detect(r)
            }
            turns = (turns + 1) % 4
            source = r; corners = c
        }
    }

    fun autoDetect() {
        val b = source ?: return
        work { corners = withContext(Dispatchers.Default) { detect(b) } }
    }

    fun confirmCrop() {
        if (source == null || busy) return
        crops[index] = Crop(turns, corners.map { PointF(it.x, it.y) })
        nextStep()
    }

    private fun cancelPreview() { previewJob?.cancel(); previewTicket++; previewBusy = false }

    fun recrop() { if (phase == Phase.EDIT) loadCrop(index) }

    /** Lewati (buang) halaman ini. */
    fun skip() {
        if (busy) return
        removeAt(index)
        nextStep()
    }

    /** Filter utama + Pertajam + Terang/Kontras. Input sudah diluruskan (lihat confirmCrop / saveRendered). */
    private fun render(b: Bitmap, plain: Boolean = false): Bitmap {
        if (plain) return OpenCvProcessor.applyFilter(b, DEFAULT_FILTER)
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

    private fun saveRendered(w: Bitmap, plain: Boolean = false): File {
        dir.mkdirs()
        val straight = OpenCvExtra.autoDeskew(w)       // luruskan otomatis (resolusi penuh)
        val out = render(straight, plain)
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

    /**
     * "Lanjut" (saveRest = false): simpan halaman ini lalu ke filter halaman berikutnya.
     * "Simpan" (saveRest = true): simpan halaman ini, sisanya tanpa filter, lalu selesai.
     */
    fun saveCurrent(saveRest: Boolean = false) {
        val w = warped ?: return
        if (busy) return
        val i = index
        work {
            val f = withContext(Dispatchers.Default) { saveRendered(w) }
            results[i]?.delete()
            results[i] = f
            if (saveRest) saveRestOriginal() else nextStep()
        }
    }

    /** Sisa halaman: pakai crop dari tahap 1, tanpa filter/pertajam/terang-kontras. */
    private fun saveRestOriginal() {
        job?.cancel()
        val my = ++ticket
        busy = true
        job = scope.launch {
            try {
                var i = results.indexOfFirst { it == null }
                while (i >= 0 && i < sources.size) {
                    progress = "Memproses ${i + 1}/${sources.size}"
                    val uri = sources[i]
                    val crop = crops[i]!!
                    val f = withContext(Dispatchers.Default) {
                        val bmp = load(uri, crop.turns) ?: return@withContext null
                        val w = OpenCvProcessor.warpPerspective(bmp, crop.corners)
                        if (w !== bmp) bmp.recycle()
                        saveRendered(w, plain = true).also { w.recycle() }
                    }
                    if (f != null) { results[i] = f; i++ } else removeAt(i)
                }
                progress = null
                nextStep()
            } finally {
                if (my == ticket) { busy = false; progress = null }
            }
        }
    }

    /** Hentikan proses simpan, lanjut manual dari halaman pertama yang belum selesai. */
    fun cancelAuto() {
        job?.cancel(); ticket++
        busy = false; progress = null
        nextStep()
    }

    private companion object {
        val DEFAULT_FILTER = ScanFilter.ORIGINAL
    }
}
