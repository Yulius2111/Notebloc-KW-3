package com.kataklik.notebloc

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "folders")
data class FolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val parentId: Long?,
    val color: Int,
    val createdAt: Long
)

@Entity(tableName = "documents")
data class DocumentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val folderId: Long?,
    val pageCount: Int,
    val sizeBytes: Long,
    val createdAt: Long
)

@Dao
interface AppDao {
    @Query("SELECT * FROM folders") fun folders(): Flow<List<FolderEntity>>
    @Query("SELECT * FROM documents") fun documents(): Flow<List<DocumentEntity>>
    @Query("SELECT * FROM folders") suspend fun allFolders(): List<FolderEntity>
    @Query("SELECT * FROM documents") suspend fun allDocs(): List<DocumentEntity>

    @Insert suspend fun insertFolder(f: FolderEntity): Long
    @Insert suspend fun insertDoc(d: DocumentEntity): Long
    @Update suspend fun updateFolder(f: FolderEntity)
    @Update suspend fun updateDoc(d: DocumentEntity)

    @Query("DELETE FROM folders WHERE id IN (:ids)") suspend fun deleteFolders(ids: List<Long>)
    @Query("DELETE FROM documents WHERE id IN (:ids)") suspend fun deleteDocs(ids: List<Long>)
}

@Database(entities = [FolderEntity::class, DocumentEntity::class], version = 1, exportSchema = false)
abstract class AppDb : RoomDatabase() {
    abstract fun dao(): AppDao

    companion object {
        @Volatile private var inst: AppDb? = null
        fun get(c: Context): AppDb = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(c.applicationContext, AppDb::class.java, "notebloc.db")
                .build().also { inst = it }
        }
    }
}
