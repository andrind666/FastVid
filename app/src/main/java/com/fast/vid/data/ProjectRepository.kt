package com.fast.vid.data

import com.fast.vid.media.VideoMetadataManager
import com.fast.vid.model.VideoMetadata
import com.fast.vid.model.VideoProject
import com.fast.vid.model.VideoSegment
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Single source of truth for offline FastVid projects.
 * Stores source URI, metadata, trim bounds, playhead, and segment list without duplicating videos.
 */
class ProjectRepository(
    private val projectDao: ProjectDao,
    private val metadataManager: VideoMetadataManager? = null,
) {

    fun observeProjects(): Flow<List<VideoProject>> {
        return projectDao.observeAllProjectsWithSegments().map { rows ->
            rows.map { it.toDomain() }
        }
    }

    suspend fun getProjectById(projectId: Long): VideoProject? {
        return projectDao.getProjectWithSegments(projectId)?.toDomain()
    }

    /**
     * Creates and persists a new FastVid project referencing the imported video URI.
     */
    suspend fun createProject(
        metadata: VideoMetadata,
        thumbnailPath: String?,
    ): VideoProject {
        val now = System.currentTimeMillis()
        val initialSegment = VideoSegment(
            orderIndex = 0,
            startMs = 0L,
            endMs = metadata.durationMs,
        )
        val projectEntity = ProjectEntity(
            title = metadata.displayName,
            sourceUri = metadata.uriString,
            thumbnailPath = thumbnailPath,
            originalDurationMs = metadata.durationMs,
            width = metadata.width,
            height = metadata.height,
            rotationDegrees = metadata.rotationDegrees,
            frameRate = metadata.frameRate,
            mimeType = metadata.mimeType,
            trimStartMs = 0L,
            trimEndMs = metadata.durationMs,
            playheadMs = 0L,
            createdAtMs = now,
            updatedAtMs = now,
        )
        val segmentEntity = ProjectSegmentEntity(
            id = initialSegment.id,
            projectId = 0L,
            orderIndex = 0,
            startMs = initialSegment.startMs,
            endMs = initialSegment.endMs,
        )
        val newId = projectDao.upsertProjectWithSegments(projectEntity, listOf(segmentEntity))
        return projectEntity.copy(id = newId).let { entity ->
            ProjectWithSegments(entity, listOf(segmentEntity.copy(projectId = newId))).toDomain()
        }
    }

    /**
     * Saves updated project state (trim bounds, split segments, playhead, title, relinked URI).
     */
    suspend fun saveProject(project: VideoProject) {
        val now = System.currentTimeMillis()
        val entity = ProjectEntity(
            id = project.id,
            title = project.title.trim().ifBlank { "Untitled Video" },
            sourceUri = project.sourceUri,
            thumbnailPath = project.thumbnailPath,
            originalDurationMs = project.originalDurationMs,
            width = project.width,
            height = project.height,
            rotationDegrees = project.rotationDegrees,
            frameRate = project.frameRate,
            mimeType = project.mimeType,
            trimStartMs = project.trimStartMs,
            trimEndMs = project.trimEndMs,
            playheadMs = project.playheadMs,
            createdAtMs = project.createdAtMs,
            updatedAtMs = now,
        )
        val segmentEntities = project.segments
            .sortedBy { it.orderIndex }
            .mapIndexed { idx, segment ->
                ProjectSegmentEntity(
                    id = segment.id,
                    projectId = project.id,
                    orderIndex = idx,
                    startMs = segment.startMs,
                    endMs = segment.endMs,
                )
            }
        projectDao.upsertProjectWithSegments(entity, segmentEntities)
    }

    /**
     * Deletes a project record and its cached small thumbnail without touching the user's original video.
     */
    suspend fun deleteProject(project: VideoProject) {
        projectDao.deleteProjectById(project.id)
        metadataManager?.deleteThumbnailFile(project.thumbnailPath)
    }

    private fun ProjectWithSegments.toDomain(): VideoProject {
        val sortedSegments = segments
            .sortedBy { it.orderIndex }
            .map { seg ->
                VideoSegment(
                    id = seg.id,
                    orderIndex = seg.orderIndex,
                    startMs = seg.startMs,
                    endMs = seg.endMs,
                )
            }
        val effectiveSegments = if (sortedSegments.isEmpty() && project.originalDurationMs > 0L) {
            listOf(
                VideoSegment(
                    orderIndex = 0,
                    startMs = project.trimStartMs.coerceIn(0L, project.originalDurationMs),
                    endMs = project.trimEndMs.coerceIn(0L, project.originalDurationMs)
                        .ifZero(project.originalDurationMs),
                )
            )
        } else {
            sortedSegments
        }
        return VideoProject(
            id = project.id,
            title = project.title,
            sourceUri = project.sourceUri,
            thumbnailPath = project.thumbnailPath,
            originalDurationMs = project.originalDurationMs,
            width = project.width,
            height = project.height,
            rotationDegrees = project.rotationDegrees,
            frameRate = project.frameRate,
            mimeType = project.mimeType,
            trimStartMs = project.trimStartMs,
            trimEndMs = project.trimEndMs,
            playheadMs = project.playheadMs,
            segments = effectiveSegments,
            createdAtMs = project.createdAtMs,
            updatedAtMs = project.updatedAtMs,
        )
    }

    private fun Long.ifZero(fallback: Long): Long = if (this == 0L) fallback else this
}
