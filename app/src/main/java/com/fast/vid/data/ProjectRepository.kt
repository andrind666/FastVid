package com.fast.vid.data

import com.fast.vid.media.VideoMetadataManager
import com.fast.vid.model.ExportResolutionPreset
import com.fast.vid.model.TextAlignMode
import com.fast.vid.model.TextAnimationType
import com.fast.vid.model.TextOverlayItem
import com.fast.vid.model.TextOverlayKind
import com.fast.vid.model.VideoMetadata
import com.fast.vid.model.VideoProject
import com.fast.vid.model.VideoSegment
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

/**
 * Single source of truth for offline FastVid multi-clip projects, text overlays, custom fonts, and favorites.
 * Stores source URIs and metadata per clip without duplicating video files.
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

    suspend fun createProject(
        metadata: VideoMetadata,
        thumbnailPath: String?,
    ): VideoProject = createProjectWithClips(listOf(metadata to thumbnailPath))

    /**
     * Creates a new multi-clip project from one or more imported videos in a single transaction.
     */
    suspend fun createProjectWithClips(
        clips: List<Pair<VideoMetadata, String?>>,
    ): VideoProject {
        require(clips.isNotEmpty()) { "At least one video clip is required." }
        val (primaryMeta, primaryThumb) = clips.first()
        val now = System.currentTimeMillis()
        val totalDuration = clips.sumOf { it.first.durationMs }

        val projectEntity = ProjectEntity(
            title = primaryMeta.displayName,
            sourceUri = primaryMeta.uriString,
            thumbnailPath = primaryThumb,
            originalDurationMs = totalDuration,
            width = primaryMeta.width,
            height = primaryMeta.height,
            rotationDegrees = primaryMeta.rotationDegrees,
            frameRate = primaryMeta.frameRate,
            mimeType = primaryMeta.mimeType,
            trimStartMs = 0L,
            trimEndMs = totalDuration,
            playheadMs = 0L,
            createdAtMs = now,
            updatedAtMs = now,
            exportResolution = ExportResolutionPreset.MATCH_FIRST.name,
        )

        val segmentEntities = clips.mapIndexed { idx, (meta, thumb) ->
            ProjectSegmentEntity(
                id = UUID.randomUUID().toString(),
                projectId = 0L,
                orderIndex = idx,
                startMs = 0L,
                endMs = meta.durationMs,
                sourceUri = meta.uriString,
                sourceDurationMs = meta.durationMs,
                displayName = meta.displayName,
                thumbnailPath = thumb,
                width = meta.width,
                height = meta.height,
                rotationDegrees = meta.rotationDegrees,
                frameRate = meta.frameRate,
                mimeType = meta.mimeType,
            )
        }

        val newId = projectDao.upsertProjectWithSegments(projectEntity, segmentEntities, emptyList())
        return projectEntity.copy(id = newId).let { entity ->
            ProjectWithSegments(
                project = entity,
                segments = segmentEntities.map { it.copy(projectId = newId) },
                textOverlays = emptyList(),
            ).toDomain()
        }
    }

    suspend fun saveProject(project: VideoProject) {
        val now = System.currentTimeMillis()
        val firstClip = project.segments.minByOrNull { it.orderIndex }
        val entity = ProjectEntity(
            id = project.id,
            title = project.title.trim().ifBlank { "Untitled Video" },
            sourceUri = firstClip?.resolvedSourceUri(project.sourceUri) ?: project.sourceUri,
            thumbnailPath = firstClip?.thumbnailPath ?: project.thumbnailPath,
            originalDurationMs = project.effectiveTimelineDurationMs,
            width = firstClip?.width?.takeIf { it > 0 } ?: project.width,
            height = firstClip?.height?.takeIf { it > 0 } ?: project.height,
            rotationDegrees = if (firstClip != null && firstClip.width > 0) firstClip.rotationDegrees else project.rotationDegrees,
            frameRate = firstClip?.frameRate ?: project.frameRate,
            mimeType = firstClip?.mimeType ?: project.mimeType,
            trimStartMs = project.trimStartMs,
            trimEndMs = project.effectiveTimelineDurationMs,
            playheadMs = project.playheadMs,
            createdAtMs = project.createdAtMs,
            updatedAtMs = now,
            exportResolution = project.exportResolution.name,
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
                    sourceUri = segment.resolvedSourceUri(project.sourceUri),
                    sourceDurationMs = segment.resolvedSourceDurationMs(project.originalDurationMs),
                    displayName = segment.displayName,
                    thumbnailPath = segment.thumbnailPath,
                    width = if (segment.width > 0) segment.width else project.width,
                    height = if (segment.height > 0) segment.height else project.height,
                    rotationDegrees = if (segment.width > 0) segment.rotationDegrees else project.rotationDegrees,
                    frameRate = segment.frameRate ?: project.frameRate,
                    mimeType = segment.mimeType ?: project.mimeType,
                )
            }
        val textEntities = project.textOverlays
            .sortedBy { it.layerOrder }
            .mapIndexed { idx, item -> item.toEntity(projectId = project.id, layerOrder = idx) }
        projectDao.upsertProjectWithSegments(entity, segmentEntities, textEntities)
    }

    suspend fun deleteProject(project: VideoProject) {
        projectDao.deleteProjectById(project.id)
        val uniqueThumbs = buildSet {
            project.thumbnailPath?.let { add(it) }
            project.segments.forEach { seg -> seg.thumbnailPath?.let { add(it) } }
        }
        uniqueThumbs.forEach { path -> metadataManager?.deleteThumbnailFile(path) }
    }

    // Custom Fonts & Favorites
    fun observeCustomFonts(): Flow<List<CustomFontEntity>> = projectDao.observeCustomFonts()

    suspend fun getCustomFonts(): List<CustomFontEntity> = projectDao.getCustomFonts()

    suspend fun addCustomFont(font: CustomFontEntity) = projectDao.insertCustomFont(font)

    suspend fun removeCustomFont(fontKey: String) = projectDao.deleteCustomFont(fontKey)

    fun observeFavoriteFontKeys(): Flow<Set<String>> =
        projectDao.observeFavoriteFontKeys().map { it.toSet() }

    suspend fun toggleFavoriteFont(fontKey: String, currentlyFavorite: Boolean) {
        if (currentlyFavorite) {
            projectDao.removeFavoriteFont(fontKey)
        } else {
            projectDao.addFavoriteFont(FavoriteFontEntity(fontKey))
        }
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
                    sourceUri = seg.sourceUri.ifBlank { project.sourceUri },
                    sourceDurationMs = if (seg.sourceDurationMs > 0L) seg.sourceDurationMs else maxOf(project.originalDurationMs, seg.endMs),
                    displayName = seg.displayName.ifBlank { project.title },
                    thumbnailPath = seg.thumbnailPath ?: project.thumbnailPath,
                    width = if (seg.width > 0) seg.width else project.width,
                    height = if (seg.height > 0) seg.height else project.height,
                    rotationDegrees = if (seg.width > 0) seg.rotationDegrees else project.rotationDegrees,
                    frameRate = seg.frameRate ?: project.frameRate,
                    mimeType = seg.mimeType ?: project.mimeType,
                )
            }
        val effectiveSegments = if (sortedSegments.isEmpty() && project.originalDurationMs > 0L) {
            listOf(
                VideoSegment(
                    orderIndex = 0,
                    startMs = project.trimStartMs.coerceIn(0L, project.originalDurationMs),
                    endMs = project.trimEndMs.coerceIn(0L, project.originalDurationMs)
                        .ifZero(project.originalDurationMs),
                    sourceUri = project.sourceUri,
                    sourceDurationMs = project.originalDurationMs,
                    displayName = project.title,
                    thumbnailPath = project.thumbnailPath,
                    width = project.width,
                    height = project.height,
                    rotationDegrees = project.rotationDegrees,
                    frameRate = project.frameRate,
                    mimeType = project.mimeType,
                )
            )
        } else {
            sortedSegments
        }
        val sortedTexts = textOverlays
            .sortedBy { it.layerOrder }
            .map { it.toDomain() }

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
            textOverlays = sortedTexts,
            exportResolution = runCatching { ExportResolutionPreset.valueOf(project.exportResolution) }
                .getOrDefault(ExportResolutionPreset.MATCH_FIRST),
            createdAtMs = project.createdAtMs,
            updatedAtMs = project.updatedAtMs,
        )
    }

    private fun TextOverlayEntity.toDomain(): TextOverlayItem = TextOverlayItem(
        id = id,
        kind = runCatching { TextOverlayKind.valueOf(kind) }.getOrDefault(TextOverlayKind.MANUAL),
        text = text,
        startMs = startMs,
        endMs = endMs,
        layerOrder = layerOrder,
        positionX = positionX,
        positionY = positionY,
        rotationDegrees = rotationDegrees,
        opacity = opacity,
        fontKey = fontKey,
        fontSizeSp = fontSizeSp,
        fontWeight = fontWeight,
        isBold = isBold,
        isItalic = isItalic,
        isUnderline = isUnderline,
        alignment = runCatching { TextAlignMode.valueOf(alignment) }.getOrDefault(TextAlignMode.CENTER),
        letterSpacing = letterSpacing,
        lineSpacingMultiplier = lineSpacingMultiplier,
        textColorArgb = textColorArgb,
        backgroundEnabled = backgroundEnabled,
        backgroundColorArgb = backgroundColorArgb,
        backgroundOpacity = backgroundOpacity,
        backgroundRounded = backgroundRounded,
        paddingDp = paddingDp,
        strokeEnabled = strokeEnabled,
        strokeColorArgb = strokeColorArgb,
        strokeWidthDp = strokeWidthDp,
        shadowEnabled = shadowEnabled,
        shadowColorArgb = shadowColorArgb,
        shadowRadiusDp = shadowRadiusDp,
        glowEnabled = glowEnabled,
        glowColorArgb = glowColorArgb,
        glowRadiusDp = glowRadiusDp,
        animationType = runCatching { TextAnimationType.valueOf(animationType) }
            .getOrDefault(TextAnimationType.NONE),
        animationDurationMs = animationDurationMs,
    )

    private fun TextOverlayItem.toEntity(projectId: Long, layerOrder: Int): TextOverlayEntity = TextOverlayEntity(
        id = id,
        projectId = projectId,
        kind = kind.name,
        text = text,
        startMs = startMs,
        endMs = endMs,
        layerOrder = layerOrder,
        positionX = positionX,
        positionY = positionY,
        rotationDegrees = rotationDegrees,
        opacity = opacity,
        fontKey = fontKey,
        fontSizeSp = fontSizeSp,
        fontWeight = fontWeight,
        isBold = isBold,
        isItalic = isItalic,
        isUnderline = isUnderline,
        alignment = alignment.name,
        letterSpacing = letterSpacing,
        lineSpacingMultiplier = lineSpacingMultiplier,
        textColorArgb = textColorArgb,
        backgroundEnabled = backgroundEnabled,
        backgroundColorArgb = backgroundColorArgb,
        backgroundOpacity = backgroundOpacity,
        backgroundRounded = backgroundRounded,
        paddingDp = paddingDp,
        strokeEnabled = strokeEnabled,
        strokeColorArgb = strokeColorArgb,
        strokeWidthDp = strokeWidthDp,
        shadowEnabled = shadowEnabled,
        shadowColorArgb = shadowColorArgb,
        shadowRadiusDp = shadowRadiusDp,
        glowEnabled = glowEnabled,
        glowColorArgb = glowColorArgb,
        glowRadiusDp = glowRadiusDp,
        animationType = animationType.name,
        animationDurationMs = animationDurationMs,
    )

    private fun Long.ifZero(fallback: Long): Long = if (this == 0L) fallback else this
}
