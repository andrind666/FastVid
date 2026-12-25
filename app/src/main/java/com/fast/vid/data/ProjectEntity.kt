package com.fast.vid.data

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

/**
 * Room entity storing project metadata, default source URI reference, export settings,
 * and playhead position. Multi-clip segments live in [ProjectSegmentEntity].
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
    val exportResolution: String = "MATCH_FIRST",
)

/**
 * Room entity storing each independent video clip on the multi-clip timeline.
 * Each clip keeps its own source URI, source duration, resolution, rotation, thumbnail, and trim range.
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
    val sourceUri: String = "",
    val sourceDurationMs: Long = 0L,
    val displayName: String = "",
    val thumbnailPath: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val rotationDegrees: Int = 0,
    val frameRate: Float? = null,
    val mimeType: String? = null,
)

/**
 * Room entity storing manual text, subtitle, and lyric layers linked to the project timeline.
 */
@Entity(
    tableName = "text_overlays",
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
data class TextOverlayEntity(
    @PrimaryKey val id: String,
    val projectId: Long,
    val kind: String,
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val layerOrder: Int,
    val positionX: Float,
    val positionY: Float,
    val rotationDegrees: Float,
    val opacity: Float,
    val fontKey: String,
    val fontSizeSp: Float,
    val fontWeight: Int,
    val isBold: Boolean,
    val isItalic: Boolean,
    val isUnderline: Boolean,
    val alignment: String,
    val letterSpacing: Float,
    val lineSpacingMultiplier: Float,
    val textColorArgb: Long,
    val backgroundEnabled: Boolean,
    val backgroundColorArgb: Long,
    val backgroundOpacity: Float,
    val backgroundRounded: Boolean,
    val paddingDp: Float,
    val strokeEnabled: Boolean,
    val strokeColorArgb: Long,
    val strokeWidthDp: Float,
    val shadowEnabled: Boolean,
    val shadowColorArgb: Long,
    val shadowRadiusDp: Float,
    val glowEnabled: Boolean,
    val glowColorArgb: Long,
    val glowRadiusDp: Float,
    val animationType: String,
    val animationDurationMs: Long,
)

@Entity(tableName = "custom_fonts")
data class CustomFontEntity(
    @PrimaryKey val fontKey: String,
    val displayName: String,
    val filePath: String,
    val importedAtMs: Long,
)

@Entity(tableName = "favorite_fonts")
data class FavoriteFontEntity(
    @PrimaryKey val fontKey: String,
)

data class ProjectWithSegments(
    @Embedded val project: ProjectEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "projectId",
    )
    val segments: List<ProjectSegmentEntity>,
    @Relation(
        parentColumn = "id",
        entityColumn = "projectId",
    )
    val textOverlays: List<TextOverlayEntity> = emptyList(),
)
