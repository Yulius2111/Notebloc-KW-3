package com.kataklik.notebloc

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {
    private val vm: MainVM by viewModels()

    // Galeri: pilih banyak foto sekaligus -> masuk antrean bulk
    private val pickLauncher = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty()) vm.scan.start(uris)
    }

    // Kamera: satu foto per ketukan, otomatis ditambahkan ke antrean sesi yang sedang berjalan
    private val cameraLauncher = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = vm.pendingCamera
        vm.pendingCamera = null
        if (ok && f != null && f.length() > 0) vm.scan.start(listOf(Uri.fromFile(f))) else f?.delete()
    }

    // Impor backup Notebloc (.nb-bak): tipe MIME tidak dikenal, jadi semua berkas ditampilkan
    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importBackup(uri)
    }

    // Ekspor: satu ZIP, nama bawaan backup_TANGGAL.zip
    private var exportName = "backup.zip"
    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) vm.exportBackup(uri, exportName)
    }
    // Izin notifikasi (Android 13+), diminta SEKALI sebelum ekspor pertama; dipakai untuk memberi tahu ekspor yang terhenti
    private val notifPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        exportLauncher.launch(exportName)
    }
    private fun startExport() {
        exportName = "backup_" + java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()) + ".zip"
        val sp = getSharedPreferences("settings", MODE_PRIVATE)
        if (android.os.Build.VERSION.SDK_INT >= 33 && !sp.getBoolean("asked_notif", false) &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            sp.edit().putBoolean("asked_notif", true).apply()
            notifPermLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else exportLauncher.launch(exportName)
    }

    private val savePdfLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val d = vm.pdfTarget
        if (uri != null && d != null) lifecycleScope.launch {
            runCatching { vm.repo.exportPdfTo(d, uri) }
                .onSuccess { Toast.makeText(this@MainActivity, "PDF tersimpan", Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(this@MainActivity, "Gagal simpan PDF: ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!OpenCvProcessor.init()) Toast.makeText(this, "OpenCV gagal dimuat", Toast.LENGTH_LONG).show()
        if (vm.pendingCamera == null) savedInstanceState?.getString("cam")?.let { vm.pendingCamera = File(it) }
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Teal)) {
                App(
                    vm, onScan = ::takePhoto, onGallery = ::pickImages,
                    onShare = ::sharePdf, onShareMany = ::sharePdfs, onSavePdf = ::savePdf,
                    onImport = { importLauncher.launch(arrayOf("*/*")) },
                    onExport = ::startExport
                )
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        vm.pendingCamera?.let { outState.putString("cam", it.path) }
    }

    private fun takePhoto() {
        val dir = File(cacheDir, "camera").apply { mkdirs() }
        val f = File(dir, "IMG_${System.currentTimeMillis()}.jpg")
        vm.pendingCamera = f
        try {
            cameraLauncher.launch(FileProvider.getUriForFile(this, "$packageName.fileprovider", f))
        } catch (e: ActivityNotFoundException) {
            vm.pendingCamera = null
            Toast.makeText(this, "Aplikasi kamera tidak ditemukan", Toast.LENGTH_LONG).show()
        }
    }

    private fun pickImages() {
        pickLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    private fun savePdf(d: DocumentEntity) {
        vm.pdfTarget = d
        savePdfLauncher.launch(d.title.replace(Regex("[\\\\/:*?\"<>|]"), "_") + ".pdf")
    }

    private fun sharePdfs(docs: List<DocumentEntity>) {
        if (docs.isEmpty()) { Toast.makeText(this, "Tidak ada dokumen untuk dibagikan", Toast.LENGTH_SHORT).show(); return }
        if (docs.size == 1) { sharePdf(docs[0]); return }
        lifecycleScope.launch {
            val uris = ArrayList<Uri>()
            docs.forEach { d ->
                val f = vm.repo.pdfForShare(d, uniqueName = true)
                uris.add(FileProvider.getUriForFile(this@MainActivity, "$packageName.fileprovider", f))
            }
            val i = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "application/pdf"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(i, "Bagikan ${docs.size} PDF"))
        }
    }

    private fun sharePdf(d: DocumentEntity) {
        lifecycleScope.launch {
            val f = vm.repo.pdfForShare(d)
            val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.fileprovider", f)
            val i = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(i, d.title))
        }
    }
}
