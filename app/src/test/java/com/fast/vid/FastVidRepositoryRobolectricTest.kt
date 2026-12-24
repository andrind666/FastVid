package com.fast.vid

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.fast.vid.data.FastVidDatabase
import com.fast.vid.data.ProjectRepository
import com.fast.vid.engine.SplitEngine
import com.fast.vid.engine.TrimEngine
import com.fast.vid.model.VideoMetadata
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FastVidRepositoryRobolectricTest {

    private lateinit var context: Context
    private lateinit var database: FastVidDatabase
    private lateinit var repository: ProjectRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, FastVidDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = ProjectRepository(database.projectDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `app identity matches FastVid and com fast vid`() {
        assertEquals("FastVid", context.getString(R.string.app_name))
        assertEquals("com.fast.vid", context.packageName)
    }

    @Test
    fun `project create trim split reopen and delete round-trip in Room`() = runTest {
        val metadata = VideoMetadata(
            uriString = "content://media/external/video/media/42",
            displayName = "BeachClip",
            durationMs = 12_000L,
            width = 1920,
            height = 1080,
            rotationDegrees = 0,
            frameRate = 30f,
            mimeType = "video/mp4",
        )

        val created = repository.createProject(metadata, thumbnailPath = null)
        assertTrue(created.id > 0L)
        assertEquals(1, created.segments.size)
        assertEquals("content://media/external/video/media/42", created.sourceUri)

        // Trim video to 1_500..10_500
        val trimmed = TrimEngine.trimSegment(created.segments, 0, 1_500L, 10_500L, created.originalDurationMs)
        assertTrue(trimmed is TrimEngine.TrimResult.Success)
        val trimSuccess = trimmed as TrimEngine.TrimResult.Success

        // Split trimmed clip at timeline 4_000ms (source 5_500ms)
        val split = SplitEngine.splitAtTimelinePosition(trimSuccess.segments, 4_000L)
        assertTrue(split is SplitEngine.SplitResult.Success)
        val splitSuccess = split as SplitEngine.SplitResult.Success

        val updated = created.copy(
            trimStartMs = trimSuccess.trimStartMs,
            trimEndMs = trimSuccess.trimEndMs,
            playheadMs = 4_000L,
            segments = splitSuccess.segments,
        )
        repository.saveProject(updated)

        // Reopen project as if app restarted
        val reopened = repository.getProjectById(created.id)
        assertNotNull(reopened)
        assertEquals("BeachClip", reopened!!.title)
        assertEquals("content://media/external/video/media/42", reopened.sourceUri)
        assertEquals(1_500L, reopened.trimStartMs)
        assertEquals(10_500L, reopened.trimEndMs)
        assertEquals(4_000L, reopened.playheadMs)
        assertEquals(2, reopened.segments.size)
        assertEquals(1_500L, reopened.segments[0].startMs)
        assertEquals(5_500L, reopened.segments[0].endMs)
        assertEquals(5_500L, reopened.segments[1].startMs)
        assertEquals(10_500L, reopened.segments[1].endMs)

        // Verify reactive list flow
        val allProjects = repository.observeProjects().first()
        assertEquals(1, allProjects.size)

        // Delete project
        repository.deleteProject(reopened)
        assertNull(repository.getProjectById(created.id))
        assertTrue(repository.observeProjects().first().isEmpty())
    }
}
