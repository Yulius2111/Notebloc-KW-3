package com.kataklik.notebloc

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class DriveAuthExpired : Exception("Token Google kedaluwarsa")
class DriveNotFound : Exception("Tidak ada di Drive")
class DriveHttpError(val code: Int, msg: String) : Exception("Drive HTTP $code: $msg")

data class RemoteFile(
    val id: String, val name: String, val isFolder: Boolean, val parentId: String?,
    val md5: String, val size: Long, val mtime: Long,
    /** Warna folder aplikasi (disimpan di appProperties Drive); null = tidak ada. */
    val color: Int? = null
)

private const val DRIVE_FMT = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"
fun driveTime(ms: Long): String =
    SimpleDateFormat(DRIVE_FMT, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))
private fun parseDriveTime(s: String): Long = runCatching {
    SimpleDateFormat(DRIVE_FMT, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(s)!!.time
}.getOrDefault(0L)

/**
 * Klien Google Drive v3 minimal lewat HTTP biasa (tanpa pustaka Google tambahan => APK tetap kecil).
 * [token] dipanggil lagi dengan force=true bila Drive menjawab 401.
 */
class DriveApi(private val token: suspend (force: Boolean) -> String) {
    companion object {
        const val FOLDER = "application/vnd.google-apps.folder"
        private const val API = "https://www.googleapis.com/drive/v3"
        private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3"
        private const val FIELDS = "id,name,mimeType,parents,md5Checksum,size,modifiedTime,appProperties"
    }

    @Volatile private var cached: String? = null
    private suspend fun bearer(force: Boolean = false): String {
        if (force || cached == null) cached = token(force)
        return cached!!
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun esc(s: String) = s.replace("\\", "\\\\").replace("'", "\\'")

    /** Jalankan [op]; 401 -> token baru sekali; 429/5xx/batas laju/IO -> tunggu lalu ulang. */
    private suspend fun <T> retry(op: (String) -> T): T {
        var attempt = 0
        var refreshed = false
        while (true) {
            try {
                val t = bearer()
                return withContext(Dispatchers.IO) { op(t) }
            } catch (e: DriveAuthExpired) {
                if (refreshed) throw e
                refreshed = true; cached = null; bearer(true)
            } catch (e: DriveHttpError) {
                val rate = e.code == 403 && e.message.orEmpty().contains("ateLimit")
                if ((e.code == 429 || e.code >= 500 || rate) && attempt < 5) { delay(1000L shl attempt); attempt++ } else throw e
            } catch (e: IOException) {
                if (attempt < 3) { delay(1500L * (attempt + 1)); attempt++ } else throw e
            }
        }
    }

    private fun open(method: String, url: String, tok: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 60_000
            setRequestProperty("Authorization", "Bearer $tok")
        }

    private fun body(c: HttpURLConnection): String {
        val code = c.responseCode
        if (code in 200..299) return c.inputStream.bufferedReader().use { it.readText() }
        val err = runCatching { c.errorStream?.bufferedReader()?.use { it.readText() } }.getOrNull().orEmpty()
        when (code) { 401 -> throw DriveAuthExpired(); 404 -> throw DriveNotFound() }
        throw DriveHttpError(code, err.take(300))
    }

    private fun json(method: String, url: String, tok: String, payload: JSONObject?): String {
        val patch = method == "PATCH"   // HttpURLConnection tidak punya PATCH -> POST + override
        val c = open(if (patch) "POST" else method, url, tok)
        if (patch) c.setRequestProperty("X-HTTP-Method-Override", "PATCH")
        if (payload != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            c.outputStream.use { it.write(payload.toString().toByteArray()) }
        }
        return try { body(c) } finally { c.disconnect() }
    }

    private fun parse(o: JSONObject) = RemoteFile(
        id = o.getString("id"), name = o.optString("name"),
        isFolder = o.optString("mimeType") == FOLDER,
        parentId = o.optJSONArray("parents")?.optString(0),
        md5 = o.optString("md5Checksum"), size = o.optString("size", "0").toLongOrNull() ?: 0L,
        mtime = parseDriveTime(o.optString("modifiedTime")),
        color = o.optJSONObject("appProperties")?.optString("nbColor")?.toIntOrNull()
    )

    private suspend fun listQuery(q: String): List<RemoteFile> {
        val out = ArrayList<RemoteFile>()
        var page: String? = null
        do {
            val url = "$API/files?q=${enc(q)}&pageSize=1000&fields=${enc("nextPageToken,files($FIELDS)")}" +
                (page?.let { "&pageToken=${enc(it)}" } ?: "")
            val o = JSONObject(retry { json("GET", url, it, null) })
            val arr = o.optJSONArray("files") ?: JSONArray()
            for (i in 0 until arr.length()) out.add(parse(arr.getJSONObject(i)))
            page = o.optString("nextPageToken").takeIf { it.isNotEmpty() }
        } while (page != null)
        return out
    }

    /** Semua berkas/folder buatan aplikasi ini (izin drive.file hanya melihat milik aplikasi) yang tidak di sampah Drive. */
    suspend fun listAll(): List<RemoteFile> = listQuery("trashed=false")
    suspend fun children(parentId: String): List<RemoteFile> = listQuery("'${esc(parentId)}' in parents and trashed=false")

    suspend fun findFolder(name: String, parentId: String): String? =
        listQuery("name='${esc(name)}' and mimeType='$FOLDER' and '${esc(parentId)}' in parents and trashed=false").firstOrNull()?.id

    suspend fun createFolder(name: String, parentId: String, colorRgb: String? = null, nbColor: Int? = null): String {
        val m = JSONObject().put("name", name).put("mimeType", FOLDER).put("parents", JSONArray().put(parentId))
        if (colorRgb != null) m.put("folderColorRgb", colorRgb)
        if (nbColor != null) m.put("appProperties", JSONObject().put("nbColor", nbColor.toString()))
        return JSONObject(retry { json("POST", "$API/files?fields=id", it, m) }).getString("id")
    }

    /** Ganti nama / pindah induk / ubah waktu-ubah. Argumen null = tidak diubah. */
    suspend fun move(id: String, newName: String?, addParent: String?, removeParent: String?, mtime: Long?) {
        val m = JSONObject()
        newName?.let { m.put("name", it) }
        mtime?.let { m.put("modifiedTime", driveTime(it)) }
        var url = "$API/files/${enc(id)}?fields=id"
        if (!addParent.isNullOrEmpty()) url += "&addParents=${enc(addParent)}"
        if (!removeParent.isNullOrEmpty()) url += "&removeParents=${enc(removeParent)}"
        retry { json("PATCH", url, it, m) }
    }

    /** Simpan warna folder aplikasi di folder Drive (appProperties, tepat sama dengan warna di HP). */
    suspend fun setFolderColor(id: String, color: Int) {
        val m = JSONObject().put("appProperties", JSONObject().put("nbColor", color.toString()))
        retry { json("PATCH", "$API/files/${enc(id)}?fields=id", it, m) }
    }

    suspend fun delete(id: String) {
        try { retry { json("DELETE", "$API/files/${enc(id)}", it, null) } } catch (_: DriveNotFound) {}
    }

    private fun mime(name: String) = when (name.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"; "png" -> "image/png"; "webp" -> "image/webp"; "txt" -> "text/plain"
        else -> "application/octet-stream"
    }

    /** Unggah (buat baru, atau timpa isi [existingId]) dengan waktu-ubah = [mtime] (menyimpan urutan halaman). */
    suspend fun upload(parentId: String, name: String, file: File, mtime: Long, existingId: String?): RemoteFile = retry { tok ->
        val meta = JSONObject().put("name", name).put("modifiedTime", driveTime(mtime))
        if (existingId == null) meta.put("parents", JSONArray().put(parentId))
        val url = (if (existingId == null) "$UPLOAD/files" else "$UPLOAD/files/${enc(existingId)}") +
            "?uploadType=resumable&fields=${enc(FIELDS)}"
        val init = open("POST", url, tok)
        if (existingId != null) init.setRequestProperty("X-HTTP-Method-Override", "PATCH")
        init.doOutput = true
        init.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        init.setRequestProperty("X-Upload-Content-Type", mime(name))
        init.setRequestProperty("X-Upload-Content-Length", file.length().toString())
        init.outputStream.use { it.write(meta.toString().toByteArray()) }
        val loc = try {
            if (init.responseCode !in 200..299) body(init)
            init.getHeaderField("Location") ?: throw DriveHttpError(init.responseCode, "tanpa Location")
        } finally { init.disconnect() }
        val put = open("PUT", loc, tok)
        put.readTimeout = 180_000
        try {
            put.doOutput = true
            put.setFixedLengthStreamingMode(file.length())
            put.setRequestProperty("Content-Type", mime(name))
            file.inputStream().use { i -> put.outputStream.use { o -> i.copyTo(o, 64 * 1024) } }
            parse(JSONObject(body(put)))
        } finally { put.disconnect() }
    }

    suspend fun download(id: String, dest: File) = retry { tok ->
        val c = open("GET", "$API/files/${enc(id)}?alt=media", tok)
        c.readTimeout = 180_000
        try {
            if (c.responseCode !in 200..299) body(c)
            c.inputStream.use { i -> dest.outputStream().use { o -> i.copyTo(o, 64 * 1024) } }
        } finally { c.disconnect() }
    }
}
