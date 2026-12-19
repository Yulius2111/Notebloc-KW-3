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
    val srcId: Long? = null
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
    @ColumnInfo(defaultValue = "0") val modifiedAt: Long = 0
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
    val srcId: Long? = null
)

@Dao
interface AppDao {
    @Query("SELECT * FROM folders") fun folders(): Flow<List<FolderEntity>>
    @Query("SELECT * FROM documents") fun documents(): Flow<List<DocumentEntity>>
    @Query("SELECT * FROM folders") suspend fun allFolders(): List<FolderEntity>
    @Query("SELECT * FROM documents") suspend fun allDocs(): List<DocumentEntity>

    @Query("SELECT * FROM folders WHERE srcId IS NOT NULL") suspend fun importedFolders(): List<FolderEntity>
    @Query("SELECT * FROM documents WHERE srcId IS NOT NULL") suspend fun importedDocs(): List<DocumentEntity>
    @Query("SELECT * FROM pages WHERE docId = :id ORDER BY idx") suspend fun pagesOf(id: Long): List<PageEntity>
    @Insert suspend fun insertPages(p: List<PageEntity>)
    @Query("DELETE FROM pages WHERE docId IN (:ids)") suspend fun deletePages(ids: List<Long>)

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

@Database(entities = [FolderEntity::class, DocumentEntity::class, PageEntity::class], version = 2, exportSchema = false)
abstract class AppDb : RoomDatabase() {
    abstract fun dao(): AppDao

    companion object {
        @Volatile private var inst: AppDb? = null
        fun get(c: Context): AppDb = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(c.applicationContext, AppDb::class.java, "notebloc.db")
                .addMigrations(MIGRATION_1_2)
                .build().also { inst = it }
        }
    }
}
