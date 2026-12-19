package com.localclipping.app.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "clip_projects")
data class ClipProjectEntity(
    @PrimaryKey val id: String,
    val title: String,
    val channel: String,
    val sourceUriOrUrl: String,
    val isLocalFile: Boolean,
    val durationMs: Long,
    val createdAt: Long
)

@Entity(
    tableName = "saved_clips",
    foreignKeys = [
        ForeignKey(
            entity = ClipProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [Index("projectId"), Index("createdAt")]
)
data class SavedClipEntity(
    @PrimaryKey val id: String,
    val projectId: String?,
    val parentTitle: String,
    val title: String,
    val channel: String,
    val filePath: String,
    val srtPath: String?,
    val aspectMode: String,
    val resolution: String,
    val durationSec: Int,
    val fileSizeBytes: Long,
    val aiScore: Int,
    val hookTitle: String,
    val clipNumber: Int,
    val createdAt: Long
)

@Entity(tableName = "export_jobs")
data class ExportJobEntity(
    @PrimaryKey val id: String,
    val workRequestId: String,
    val title: String,
    val status: String, // QUEUED, RUNNING, SUCCEEDED, FAILED, CANCELLED
    val progressPercent: Int,
    val outputPath: String?,
    val errorMessage: String?,
    val createdAt: Long,
    val updatedAt: Long
)
