package com.fast.vid.data

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

/**
 * Room entity storing project metadata, source URI reference (never duplicating video files),
 * trim bounds, and playhead position.
 */
@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val sourceUri: String,
    val thumbnailPath: String?,
    val originalDurationMs: Long,
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    val frameRate: Float?,
    val mimeType: String?,
    val trimStartMs: Long,
    val trimEndMs: Long,
    val playheadMs: Long,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

/**
 * Room entity storing each non-destructive timeline segment referencing the parent project's source URI.
 */
@Entity(
    tableName = "project_segments",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["projectId"])],
)
data class ProjectSegmentEntity(
    @PrimaryKey val id: String,
    val projectId: Long,
    val orderIndex: Int,
    val startMs: Long,
    val endMs: Long,
)

data class ProjectWithSegments(
    @Embedded val project: ProjectEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "projectId",
    )
    val segments: List<ProjectSegmentEntity>,
)
