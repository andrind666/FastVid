package com.fast.vid

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.fast.vid.data.CustomFontEntity
import com.fast.vid.data.FastVidDatabase
import com.fast.vid.data.ProjectRepository
import com.fast.vid.engine.SplitEngine
import com.fast.vid.engine.TrimEngine
import com.fast.vid.model.TextAnimationType
import com.fast.vid.model.TextOverlayItem
import com.fast.vid.model.TextOverlayKind
import com.fast.vid.model.TextStylePreset
import com.fast.vid.model.VideoMetadata
import com.fast.vid.model.applyPreset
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
    fun `project create trim split text overlays reopen and delete round-trip in Room`() = runTest {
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

        val trimmed = TrimEngine.trimSegment(created.segments, 0, 1_500L, 10_500L, created.originalDurationMs)
        val trimSuccess = trimmed as TrimEngine.TrimResult.Success

        val split = SplitEngine.splitAtTimelinePosition(trimSuccess.segments, 4_000L)
        val splitSuccess = split as SplitEngine.SplitResult.Success

        val manualText = TextOverlayItem(
            id = "txt-1",
            kind = TextOverlayKind.MANUAL,
            text = "Summer Vibes",
            startMs = 500L,
            endMs = 3_500L,
            layerOrder = 0,
        ).applyPreset(TextStylePreset.KARAOKE).copy(
            positionX = 0.42f,
            positionY = 0.25f,
            rotationDegrees = -8f,
            animationType = TextAnimationType.SLIDE_UP,
            animationDurationMs = 400L,
        )

        val lyricLine = TextOverlayItem(
            id = "lyr-1",
            kind = TextOverlayKind.LYRICS,
            text = "Waves crashing on the shore",
            startMs = 2_000L,
            endMs = 6_000L,
            layerOrder = 1,
        ).applyPreset(TextStylePreset.LYRICS)

        val updated = created.copy(
            trimStartMs = trimSuccess.trimStartMs,
            trimEndMs = trimSuccess.trimEndMs,
            playheadMs = 4_000L,
            segments = splitSuccess.segments,
            textOverlays = listOf(manualText, lyricLine),
        )
        repository.saveProject(updated)

        val reopened = repository.getProjectById(created.id)
        assertNotNull(reopened)
        assertEquals(2, reopened!!.segments.size)
        assertEquals(2, reopened.textOverlays.size)

        val savedText = reopened.textOverlays.first { it.id == "txt-1" }
        assertEquals("Summer Vibes", savedText.text)
        assertEquals(0.42f, savedText.positionX, 0.001f)
        assertEquals(0.25f, savedText.positionY, 0.001f)
        assertEquals(-8f, savedText.rotationDegrees, 0.001f)
        assertEquals(TextAnimationType.SLIDE_UP, savedText.animationType)
        assertTrue(savedText.glowEnabled)

        val savedLyric = reopened.textOverlays.first { it.id == "lyr-1" }
        assertEquals(TextOverlayKind.LYRICS, savedLyric.kind)
        assertEquals(2_000L, savedLyric.startMs)
        assertEquals(6_000L, savedLyric.endMs)

        // Custom font and favorites persistence
        repository.addCustomFont(
            CustomFontEntity("custom:abc123", "MyBrandFont", "/data/fonts/brand.ttf", 123L)
        )
        repository.toggleFavoriteFont("custom:abc123", currentlyFavorite = false)
        assertEquals(1, repository.getCustomFonts().size)
        assertTrue("custom:abc123" in repository.observeFavoriteFontKeys().first())

        repository.deleteProject(reopened)
        assertNull(repository.getProjectById(created.id))
        assertTrue(repository.observeProjects().first().isEmpty())
    }

    @Test
    fun `multi-clip project persists per-clip URIs dimensions order and export resolution`() = runTest {
        val clipA = VideoMetadata(
            uriString = "content://media/external/video/A",
            displayName = "ClipA",
            durationMs = 10_000L,
            width = 1080,
            height = 1920,
            rotationDegrees = 0,
            frameRate = 30f,
            mimeType = "video/mp4",
        )
        val clipB = VideoMetadata(
            uriString = "content://media/external/video/B",
            displayName = "ClipB",
            durationMs = 15_000L,
            width = 1920,
            height = 1080,
            rotationDegrees = 0,
            frameRate = 60f,
            mimeType = "video/mp4",
        )
        val created = repository.createProjectWithClips(listOf(clipA to null, clipB to null))
        assertEquals(2, created.segments.size)
        assertEquals(25_000L, created.effectiveTimelineDurationMs)

        val reordered = created.copy(
            segments = listOf(
                created.segments[1].copy(orderIndex = 0, startMs = 2_000L, endMs = 12_000L),
                created.segments[0].copy(orderIndex = 1, startMs = 0L, endMs = 8_000L),
            ),
            exportResolution = com.fast.vid.model.ExportResolutionPreset.FHD_1080P_PORTRAIT,
        )
        repository.saveProject(reordered)

        val reopened = repository.getProjectById(created.id)
        assertNotNull(reopened)
        assertEquals(com.fast.vid.model.ExportResolutionPreset.FHD_1080P_PORTRAIT, reopened!!.exportResolution)
        assertEquals(18_000L, reopened.effectiveTimelineDurationMs)
        assertEquals("content://media/external/video/B", reopened.segments[0].sourceUri)
        assertEquals(1920, reopened.segments[0].width)
        assertEquals(1080, reopened.segments[0].height)
        assertEquals(60f, reopened.segments[0].frameRate)
        assertEquals("content://media/external/video/A", reopened.segments[1].sourceUri)
        assertEquals(10_000L, reopened.segments[1].sourceDurationMs)

        repository.deleteProject(reopened)
        assertNull(repository.getProjectById(created.id))
    }
}
