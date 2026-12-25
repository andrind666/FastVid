package com.fast.vid.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ProjectDao {

    @Transaction
    @Query("SELECT * FROM projects ORDER BY updatedAtMs DESC")
    fun observeAllProjectsWithSegments(): Flow<List<ProjectWithSegments>>

    @Transaction
    @Query("SELECT * FROM projects WHERE id = :projectId")
    suspend fun getProjectWithSegments(projectId: Long): ProjectWithSegments?

    @Transaction
    @Query("SELECT * FROM projects WHERE id = :projectId")
    fun observeProjectWithSegments(projectId: Long): Flow<ProjectWithSegments?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProject(project: ProjectEntity): Long

    @Update
    suspend fun updateProject(project: ProjectEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSegments(segments: List<ProjectSegmentEntity>)

    @Query("DELETE FROM project_segments WHERE projectId = :projectId")
    suspend fun deleteSegmentsForProject(projectId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTextOverlays(overlays: List<TextOverlayEntity>)

    @Query("DELETE FROM text_overlays WHERE projectId = :projectId")
    suspend fun deleteTextOverlaysForProject(projectId: Long)

    @Query("DELETE FROM projects WHERE id = :projectId")
    suspend fun deleteProjectById(projectId: Long)

    @Transaction
    suspend fun upsertProjectWithSegments(
        project: ProjectEntity,
        segments: List<ProjectSegmentEntity>,
        textOverlays: List<TextOverlayEntity> = emptyList(),
    ): Long {
        val projectId = if (project.id == 0L) {
            insertProject(project)
        } else {
            updateProject(project)
            project.id
        }
        deleteSegmentsForProject(projectId)
        insertSegments(segments.mapIndexed { idx, segment ->
            segment.copy(projectId = projectId, orderIndex = idx)
        })
        deleteTextOverlaysForProject(projectId)
        if (textOverlays.isNotEmpty()) {
            insertTextOverlays(textOverlays.map { it.copy(projectId = projectId) })
        }
        return projectId
    }

    // Custom fonts & favorites
    @Query("SELECT * FROM custom_fonts ORDER BY importedAtMs DESC")
    fun observeCustomFonts(): Flow<List<CustomFontEntity>>

    @Query("SELECT * FROM custom_fonts ORDER BY importedAtMs DESC")
    suspend fun getCustomFonts(): List<CustomFontEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCustomFont(font: CustomFontEntity)

    @Query("DELETE FROM custom_fonts WHERE fontKey = :fontKey")
    suspend fun deleteCustomFont(fontKey: String)

    @Query("SELECT fontKey FROM favorite_fonts")
    fun observeFavoriteFontKeys(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addFavoriteFont(entry: FavoriteFontEntity)

    @Query("DELETE FROM favorite_fonts WHERE fontKey = :fontKey")
    suspend fun removeFavoriteFont(fontKey: String)
}
