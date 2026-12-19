package com.kataklik.notebloc

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * Penjaga ekspor. Sebelum ekspor dimulai ditulis penanda "sedang berjalan"; dihapus saat selesai
 * atau gagal yang tertangkap. Jika aplikasi tertutup paksa / mati di tengah ekspor, penanda tetap
 * ada, sehingga saat aplikasi dibuka lagi kita tahu ekspor itu terhenti dan memberi tahu pengguna
 * (popup di dalam aplikasi dengan tombol ✕, plus notifikasi bila izin notifikasi diberikan).
 */
object ExportGuard {
    private const val CH = "export_status"
    private const val NOTIF_ID = 4711

    private fun p(c: Context) = c.getSharedPreferences("export_guard", Context.MODE_PRIVATE)

    fun begin(c: Context, name: String) {
        p(c).edit().clear().putBoolean("pending", true).putString("name", name)
            .putString("stage", "Memulai").putLong("t", System.currentTimeMillis()).commit()
    }

    fun stage(c: Context, s: String) { p(c).edit().putString("stage", s).apply() }

    fun finish(c: Context) { p(c).edit().clear().commit() }

    /** Pesan jika ekspor sebelumnya terhenti (lalu penanda dibersihkan); null jika tidak ada. */
    fun takeInterrupted(c: Context): String? {
        val sp = p(c)
        if (!sp.getBoolean("pending", false)) return null
        val name = sp.getString("name", "backup.zip") ?: "backup.zip"
        val stage = sp.getString("stage", "") ?: ""
        sp.edit().clear().commit()
        return "Ekspor \"$name\" tidak selesai karena aplikasi tertutup atau berhenti" +
            (if (stage.isNotBlank()) " saat \"$stage\"" else "") +
            ".\n\nBerkas ZIP itu kemungkinan tidak lengkap atau rusak. Hapus berkas tersebut lalu ekspor ulang."
    }

    private const val CH_PROG = "export_progress"
    private const val PROG_ID = 4712

    private fun canNotify(c: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun openApp(c: Context) = PendingIntent.getActivity(
        c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun progChannel(nm: NotificationManagerCompat) = nm.createNotificationChannel(
        NotificationChannelCompat.Builder(CH_PROG, NotificationManagerCompat.IMPORTANCE_LOW)
            .setName("Kemajuan ekspor backup").build()
    )

    /** Notifikasi berjalan dengan bar kemajuan + perkiraan sisa waktu. */
    @SuppressLint("MissingPermission")
    fun progress(c: Context, done: Int, total: Int, eta: String) {
        runCatching {
            if (!canNotify(c)) return
            val nm = NotificationManagerCompat.from(c)
            progChannel(nm)
            nm.notify(
                PROG_ID,
                NotificationCompat.Builder(c, CH_PROG)
                    .setSmallIcon(android.R.drawable.stat_sys_upload)
                    .setContentTitle("Mengekspor backup ${done}/${total}")
                    .setContentText(eta)
                    .setProgress(total.coerceAtLeast(1), done, false)
                    .setOngoing(true).setOnlyAlertOnce(true)
                    .setContentIntent(openApp(c))
                    .build()
            )
        }
    }

    fun cancelProgress(c: Context) { runCatching { NotificationManagerCompat.from(c).cancel(PROG_ID) } }

    @SuppressLint("MissingPermission")
    fun done(c: Context, name: String) {
        runCatching {
            if (!canNotify(c)) { cancelProgress(c); return }
            val nm = NotificationManagerCompat.from(c)
            progChannel(nm)
            nm.notify(
                PROG_ID,
                NotificationCompat.Builder(c, CH_PROG)
                    .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                    .setContentTitle("Ekspor selesai")
                    .setContentText(name)
                    .setAutoCancel(true).setContentIntent(openApp(c))
                    .build()
            )
        }
    }

    @SuppressLint("MissingPermission")
    fun notify(c: Context, msg: String) {
        runCatching {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return
            val nm = NotificationManagerCompat.from(c)
            nm.createNotificationChannel(
                NotificationChannelCompat.Builder(CH, NotificationManagerCompat.IMPORTANCE_HIGH)
                    .setName("Status ekspor backup").build()
            )
            val open = PendingIntent.getActivity(
                c, 0, Intent(c, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val n = NotificationCompat.Builder(c, CH)
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle("Ekspor backup tidak selesai")
                .setContentText(msg.substringBefore('\n'))
                .setStyle(NotificationCompat.BigTextStyle().bigText(msg))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(open)
                .build()
            nm.notify(NOTIF_ID, n)
        }
    }
}
