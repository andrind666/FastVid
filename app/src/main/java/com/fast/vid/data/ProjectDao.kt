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

    @Query("DELETE FROM projects WHERE id = :projectId")
    suspend fun deleteProjectById(projectId: Long)

    @Transaction
    suspend fun upsertProjectWithSegments(
        project: ProjectEntity,
        segments: List<ProjectSegmentEntity>,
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
        return projectId
    }
}
