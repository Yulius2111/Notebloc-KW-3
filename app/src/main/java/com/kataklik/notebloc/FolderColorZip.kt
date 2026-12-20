package com.kataklik.notebloc

/**
 * Warna folder di ZIP ekspor: disimpan di kolom "extra" entri folder (ID 0x4B4E, 4 byte ARGB).
 * Tidak menambah berkas apa pun ke ZIP; pembaca ZIP lain mengabaikannya.
 */
object FolderColorZip {
    private const val ID = 0x4B4E

    fun extra(color: Int): ByteArray = byteArrayOf(
        (ID and 0xff).toByte(), (ID shr 8).toByte(), 4, 0,
        (color ushr 24).toByte(), (color ushr 16).toByte(), (color ushr 8).toByte(), color.toByte()
    )

    fun parse(extra: ByteArray?): Int? {
        if (extra == null) return null
        var i = 0
        while (i + 4 <= extra.size) {
            val id = (extra[i].toInt() and 0xff) or ((extra[i + 1].toInt() and 0xff) shl 8)
            val n = (extra[i + 2].toInt() and 0xff) or ((extra[i + 3].toInt() and 0xff) shl 8)
            if (id == ID && n == 4 && i + 8 <= extra.size) {
                return ((extra[i + 4].toInt() and 0xff) shl 24) or ((extra[i + 5].toInt() and 0xff) shl 16) or
                    ((extra[i + 6].toInt() and 0xff) shl 8) or (extra[i + 7].toInt() and 0xff)
            }
            i += 4 + n
        }
        return null
    }
}
