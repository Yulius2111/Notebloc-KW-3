package com.kataklik.notebloc

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "folders")
data class FolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val parentId: Long?,
    val color: Int,
    val createdAt: Long,
    val srcId: Long? = null,
    /** Waktu masuk Tempat sampah (ms); null = aktif. Dihapus permanen setelah 30 hari. */
    val deletedAt: Long? = null,
    /** Urutan manual (seret-lepas); 0 = belum diatur (tampil paling atas, terbaru dulu). */
    @ColumnInfo(defaultValue = "0") val sortPos: Int = 0
)

@Entity(tableName = "documents")
data class DocumentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val folderId: Long?,
    val pageCount: Int,
    val sizeBytes: Long,
    val createdAt: Long,
    val srcId: Long? = null,
    @ColumnInfo(defaultValue = "0") val modifiedAt: Long = 0,
    val deletedAt: Long? = null,
    @ColumnInfo(defaultValue = "0") val sortPos: Int = 0
)

/** Metadata per halaman (judul, catatan, OCR, coretan, parameter crop). Gambar ada di docs/<id>/pNNN.jpg. */
@Entity(tableName = "pages", indices = [Index("docId")])
data class PageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val docId: Long,
    val idx: Int,
    val title: String = "",
    val note: String = "",
    val ocr: String = "",
    val markup: String? = null,
    val processInfo: String? = null,
    val originalName: String = "",
    val jpgQuality: Int = 80,
    val width: Int = 0,
    val height: Int = 0,
    val createdAt: Long = 0,
    val modifiedAt: Long = 0,
    val srcId: Long? = null,
    /** Nama berkas gambar halaman (dengan ekstensi) di docs/<id>/. Kunci penghubung ke berkas; judul halaman = nama berkas. */
    @ColumnInfo(defaultValue = "''") val fileName: String = ""
)

@Dao
interface AppDao {
    // Hanya item AKTIF (tidak di Tempat sampah)
    @Query("SELECT * FROM folders WHERE deletedAt IS NULL") fun folders(): Flow<List<FolderEntity>>
    @Query("SELECT * FROM documents WHERE deletedAt IS NULL") fun documents(): Flow<List<DocumentEntity>>
    @Query("SELECT * FROM folders WHERE deletedAt IS NULL") suspend fun allFolders(): List<FolderEntity>
    @Query("SELECT * FROM documents WHERE deletedAt IS NULL") suspend fun allDocs(): List<DocumentEntity>

    // Tempat sampah + semuanya
    @Query("SELECT * FROM folders WHERE deletedAt IS NOT NULL") fun trashedFolders(): Flow<List<FolderEntity>>
    @Query("SELECT * FROM documents WHERE deletedAt IS NOT NULL") fun trashedDocs(): Flow<List<DocumentEntity>>
    @Query("SELECT * FROM folders") suspend fun everyFolder(): List<FolderEntity>
    @Query("SELECT * FROM documents") suspend fun everyDoc(): List<DocumentEntity>
    @Query("UPDATE folders SET deletedAt = :t WHERE id IN (:ids)") suspend fun markFolders(ids: List<Long>, t: Long?)
    @Query("UPDATE documents SET deletedAt = :t WHERE id IN (:ids)") suspend fun markDocs(ids: List<Long>, t: Long?)

    @Query("SELECT * FROM folders WHERE srcId IS NOT NULL AND deletedAt IS NULL") suspend fun importedFolders(): List<FolderEntity>
    @Query("SELECT * FROM documents WHERE srcId IS NOT NULL AND deletedAt IS NULL") suspend fun importedDocs(): List<DocumentEntity>
    @Query("SELECT * FROM pages WHERE docId = :id ORDER BY idx") suspend fun pagesOf(id: Long): List<PageEntity>
    @Query("SELECT DISTINCT docId FROM pages WHERE note != ''") fun docsWithNotes(): Flow<List<Long>>
    @Insert suspend fun insertPages(p: List<PageEntity>)
    @Update suspend fun updatePages(p: List<PageEntity>)
    @Query("UPDATE folders SET sortPos = :p WHERE id = :id") suspend fun setFolderPos(id: Long, p: Int)
    @Query("UPDATE documents SET sortPos = :p WHERE id = :id") suspend fun setDocPos(id: Long, p: Int)
    @Query("DELETE FROM pages WHERE docId IN (:ids)") suspend fun deletePages(ids: List<Long>)
    @Query("DELETE FROM pages WHERE docId = :id AND idx = :idx") suspend fun deletePage(id: Long, idx: Int)
    @Query("DELETE FROM pages WHERE docId = :id AND fileName = :name") suspend fun deletePageByName(id: Long, name: String)

    @Insert suspend fun insertFolder(f: FolderEntity): Long
    @Insert suspend fun insertDoc(d: DocumentEntity): Long
    @Update suspend fun updateFolder(f: FolderEntity)
    @Update suspend fun updateDoc(d: DocumentEntity)

    @Query("DELETE FROM folders WHERE id IN (:ids)") suspend fun deleteFolders(ids: List<Long>)
    @Query("DELETE FROM documents WHERE id IN (:ids)") suspend fun deleteDocs(ids: List<Long>)
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE folders ADD COLUMN srcId INTEGER")
        db.execSQL("ALTER TABLE documents ADD COLUMN srcId INTEGER")
        db.execSQL("ALTER TABLE documents ADD COLUMN modifiedAt INTEGER NOT NULL DEFAULT 0")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS pages (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "docId INTEGER NOT NULL, idx INTEGER NOT NULL, title TEXT NOT NULL, note TEXT NOT NULL, " +
                "ocr TEXT NOT NULL, markup TEXT, processInfo TEXT, originalName TEXT NOT NULL, " +
                "jpgQuality INTEGER NOT NULL, width INTEGER NOT NULL, height INTEGER NOT NULL, " +
                "createdAt INTEGER NOT NULL, modifiedAt INTEGER NOT NULL, srcId INTEGER)"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_pages_docId ON pages (docId)")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE folders ADD COLUMN deletedAt INTEGER")
        db.execSQL("ALTER TABLE documents ADD COLUMN deletedAt INTEGER")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE folders ADD COLUMN sortPos INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE documents ADD COLUMN sortPos INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE pages ADD COLUMN fileName TEXT NOT NULL DEFAULT ''")
    }
}

@Database(entities = [FolderEntity::class, DocumentEntity::class, PageEntity::class], version = 5, exportSchema = false)
abstract class AppDb : RoomDatabase() {
    abstract fun dao(): AppDao

    companion object {
        @Volatile private var inst: AppDb? = null
        fun get(c: Context): AppDb = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(c.applicationContext, AppDb::class.java, "notebloc.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .build().also { inst = it }
        }
    }
}
