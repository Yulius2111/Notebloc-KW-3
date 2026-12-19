package com.kataklik.notebloc

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Ekspor sebagian: folder (beserta isinya) dan dokumen yang dipilih. null = ekspor semua. */
data class ExportSelection(val folderIds: Set<Long>, val docIds: Set<Long>)

data class ExportResult(val folders: Int, val docs: Int, val pages: Int) {
    fun report(name: String) = "Ekspor selesai:\n• $folders folder, $docs dokumen, $pages halaman\n• Berkas: $name"
}

/**
 * Ekspor = satu berkas ZIP (default backup_YYYY-MM-DD.zip). Tata letak:
 *
 *   backup.json                      info umum + daftar folder + checksum SHA-256 semua berkas (ditulis PALING AKHIR)
 *   folder_Amir/
 *     folder_Binatang/
 *       dokumen_Kucing/
 *         IMG_0001.jpg               halaman, memakai nama berkas asli
 *         thumbnail/
 *           IMG_0001.jpg             thumbnail halaman
 *           IMG_0001.txt             judul + catatan + OCR (jika ada)
 *           _doc_cover.jpg           thumbnail dokumen pilihan pengguna (hanya bila diganti; dicatat di meta.json: "cover")
 *           meta.json                semua data pengelolaan dokumen & halaman
 *   dokumen_TanpaFolder/...          dokumen di akar langsung di akar ZIP
 *
 * Impor membaca format ini lagi lewat NbBakImporter (mencari thumbnail/meta.json).
 */
class BackupExporter(private val ctx: Context, private val repo: Repo) {

    private val bad = Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]")
    private fun clean(s: String): String = bad.replace(s, "_").trim().trimEnd('.').ifEmpty { "_" }.take(80)

    suspend fun run(
        uri: Uri, only: ExportSelection?, progress: (String) -> Unit,
        onCount: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): ExportResult = withContext(Dispatchers.IO) {
        val dao = AppDb.get(ctx).dao()
        val allF = dao.allFolders()
        val allD = dao.allDocs()
        val folders: List<FolderEntity>
        val docs: List<DocumentEntity>
        if (only == null) { folders = allF; docs = allD } else {
            // folder terpilih + seluruh isinya; folder induk yang tidak dipilih tidak ikut (jadi di akar ZIP)
            val sub = HashSet<Long>()
            only.folderIds.forEach { sub.add(it); sub.addAll(descendantIds(allF, it)) }
            folders = allF.filter { it.id in sub }
            docs = allD.filter { it.id in only.docIds || it.folderId in sub }
        }

        // ---- jalur folder, nama unik per induk ----
        val used = HashMap<String, HashSet<String>>()
        fun unique(parent: String, base: String): String {
            val set = used.getOrPut(parent) { HashSet() }
            var n = base; var k = 2
            while (!set.add(n.lowercase())) n = "${base}_${k++}"
            return n
        }
        val byId = folders.associateBy { it.id }
        val paths = HashMap<Long, String>()
        fun pathOf(id: Long, depth: Int = 0): String {
            paths[id]?.let { return it }
            val f = byId[id] ?: return ""
            val parent = if (f.parentId == null || depth > 100) "" else pathOf(f.parentId, depth + 1)
            val p = (if (parent.isEmpty()) "" else "$parent/") + unique(parent, clean("folder_" + f.name))
            paths[id] = p
            return p
        }
        folders.sortedBy { it.id }.forEach { pathOf(it.id) }

        val sums = LinkedHashMap<String, String>()   // path di ZIP -> SHA-256 (untuk cek integritas saat impor)
        val rootJson = JSONObject()
        val folderArr = JSONArray()
        var nPages = 0; var nDocs = 0

        ctx.contentResolver.openOutputStream(uri, "w")!!.use { os ->
            ZipOutputStream(BufferedOutputStream(os, 1 shl 16)).use { z ->
                z.setLevel(1)
                for (f in folders.sortedBy { it.id }) {
                    val p = paths[f.id] ?: continue
                    z.putNextEntry(ZipEntry("$p/")); z.closeEntry()
                    folderArr.put(JSONObject().put("path", p).put("name", f.name).put("color", f.color).put("createdAt", f.createdAt))
                }

                for ((i, d) in docs.sortedBy { it.id }.withIndex()) {
                    progress("Mengekspor dokumen ${i + 1}/${docs.size}…")
                    onCount(i, docs.size)
                    val parent = d.folderId?.let { paths[it] } ?: ""
                    val dp = (if (parent.isEmpty()) "" else "$parent/") + unique(parent, clean("dokumen_" + d.title))
                    val files = repo.pageFiles(d.id)
                    val ents = repo.pagesOf(d.id).associateBy { it.idx }
                    val names = hashSetOf("_doc_cover")
                    val pageArr = JSONArray()

                    files.forEachIndexed { k, f ->
                        val e = ents[k + 1]
                        val orig = e?.originalName?.substringAfterLast('/')?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
                        var base = clean(orig ?: e?.title?.takeIf { it.isNotBlank() } ?: "halaman_%03d".format(k + 1))
                        var b = base; var n = 2
                        while (!names.add(b.lowercase())) b = "${base}_${n++}"
                        base = b
                        val ext = ImageCodec.sniffExt(f)      // halaman bisa JPG / PNG / WebP

                        put(z, "$dp/$base.$ext", f, sums)
                        val tf = File(repo.docDir(d.id), "t%03d.jpg".format(k + 1))
                        val thumb = if (tf.exists()) tf.readBytes() else makeThumb(f)
                        if (thumb != null) put(z, "$dp/thumbnail/$base.jpg", thumb, sums)

                        val note = e?.note.orEmpty(); val ocr = e?.ocr.orEmpty(); val title = e?.title.orEmpty()
                        if (note.isNotBlank() || ocr.isNotBlank() || title.isNotBlank()) {
                            val txt = buildString {
                                if (title.isNotBlank()) append(title).append("\n\n")
                                if (note.isNotBlank()) append(note).append("\n\n")
                                if (ocr.isNotBlank()) append("--- OCR ---\n").append(ocr).append('\n')
                            }
                            put(z, "$dp/thumbnail/$base.txt", txt.toByteArray(), sums)
                        }
                        pageArr.put(
                            JSONObject()
                                .put("file", "$base.$ext").put("thumb", if (thumb != null) "$base.jpg" else JSONObject.NULL)
                                .put("index", k + 1).put("title", title).put("note", note).put("ocr", ocr)
                                .put("markup", e?.markup ?: JSONObject.NULL).put("processInfo", e?.processInfo ?: JSONObject.NULL)
                                .put("originalName", e?.originalName.orEmpty())
                                .put("width", e?.width ?: 0).put("height", e?.height ?: 0)
                                .put("quality", e?.jpgQuality ?: 80)
                                .put("createdAt", e?.createdAt ?: d.createdAt).put("modifiedAt", e?.modifiedAt ?: d.createdAt)
                        )
                        nPages++
                    }
                    // thumbnail dokumen pilihan pengguna: 1 berkas, ikut masuk folder thumbnail/ bersama meta.json
                    val cv = repo.customCover(d.id)
                    val hasCover = cv.exists()
                    if (hasCover) put(z, "$dp/thumbnail/_doc_cover.jpg", cv, sums)
                    val meta = JSONObject().put("format", 1).put("title", d.title)
                        .put("createdAt", d.createdAt).put("modifiedAt", d.modifiedAt)
                        .put("cover", if (hasCover) "_doc_cover.jpg" else JSONObject.NULL)
                        .put("pages", pageArr)
                    put(z, "$dp/thumbnail/meta.json", meta.toString(2).toByteArray(), sums)
                    nDocs++
                }

                rootJson.put("format", 1).put("app", "Notebloc KW").put("exportedAt", System.currentTimeMillis())
                    .put("folders", folderArr)
                    .put("counts", JSONObject().put("folders", folders.size).put("docs", nDocs).put("pages", nPages))
                    .put("checksumAlgo", "SHA-256")
                    .put("checksums", JSONObject().also { o -> sums.forEach { (k, v) -> o.put(k, v) } })
                // backup.json ditulis terakhir: kalau tidak ada di ZIP, berarti ekspor tidak selesai
                z.putNextEntry(ZipEntry("backup.json")); z.write(rootJson.toString(2).toByteArray()); z.closeEntry()
            }
        }
        ExportResult(folders.size, nDocs, nPages)
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    private fun put(z: ZipOutputStream, name: String, f: File, sums: MutableMap<String, String>) {
        val md = MessageDigest.getInstance("SHA-256")
        z.putNextEntry(ZipEntry(name))
        f.inputStream().use { i ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val r = i.read(buf)
                if (r < 0) break
                md.update(buf, 0, r)
                z.write(buf, 0, r)
            }
        }
        z.closeEntry()
        sums[name] = hex(md.digest())
    }

    private fun put(z: ZipOutputStream, name: String, b: ByteArray, sums: MutableMap<String, String>) {
        z.putNextEntry(ZipEntry(name)); z.write(b); z.closeEntry()
        sums[name] = hex(MessageDigest.getInstance("SHA-256").digest(b))
    }

    /** Thumbnail persegi (potong tengah, maks 480px) untuk halaman yang belum punya thumbnail. */
    private fun makeThumb(src: File): ByteArray? = runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(src.path, o)
        var s = 1
        while (o.outWidth / (s * 2) >= 480 && o.outHeight / (s * 2) >= 480) s *= 2
        val b = BitmapFactory.decodeFile(src.path, BitmapFactory.Options().apply { inSampleSize = s }) ?: return@runCatching null
        val side = minOf(b.width, b.height)
        val sq = Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side)
        val t = minOf(480, side)
        val out = if (t != side) Bitmap.createScaledBitmap(sq, t, t, true) else sq
        val bos = ByteArrayOutputStream()
        out.compress(Bitmap.CompressFormat.JPEG, 80, bos)
        if (out !== sq) out.recycle()
        if (sq !== b) sq.recycle()
        b.recycle()
        bos.toByteArray()
    }.getOrNull()
}
