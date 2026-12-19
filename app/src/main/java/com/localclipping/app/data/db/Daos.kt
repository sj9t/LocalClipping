package com.localclipping.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ClipProjectDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(project: ClipProjectEntity)

    @Query("SELECT * FROM clip_projects ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<ClipProjectEntity>>

    @Query("SELECT * FROM clip_projects WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ClipProjectEntity?
}

@Dao
interface SavedClipDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(clip: SavedClipEntity)

    @Query("SELECT * FROM saved_clips ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<SavedClipEntity>>

    @Query("SELECT * FROM saved_clips ORDER BY createdAt DESC")
    suspend fun getAll(): List<SavedClipEntity>

    @Query("DELETE FROM saved_clips WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT * FROM saved_clips WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): SavedClipEntity?
}

@Dao
interface ExportJobDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(job: ExportJobEntity)

    @Query("SELECT * FROM export_jobs ORDER BY createdAt DESC LIMIT 50")
    fun observeRecent(): Flow<List<ExportJobEntity>>

    @Query(
        "UPDATE export_jobs SET status = :status, progressPercent = :progress, outputPath = :outputPath, errorMessage = :error, updatedAt = :updatedAt WHERE id = :id"
    )
    suspend fun updateStatus(
        id: String,
        status: String,
        progress: Int,
        outputPath: String?,
        error: String?,
        updatedAt: Long
    )

    @Query("DELETE FROM export_jobs WHERE status IN ('SUCCEEDED', 'FAILED', 'CANCELLED')")
    suspend fun clearCompleted()
}
