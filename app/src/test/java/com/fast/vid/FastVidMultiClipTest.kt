package com.fast.vid

import com.fast.vid.engine.ClipManagementEngine
import com.fast.vid.engine.SplitEngine
import com.fast.vid.engine.TextOverlayEngine
import com.fast.vid.engine.TimelineEngine
import com.fast.vid.engine.TrimEngine
import com.fast.vid.model.ClipInsertMode
import com.fast.vid.model.ExportResolutionPreset
import com.fast.vid.model.TextOverlayItem
import com.fast.vid.model.VideoMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FastVidMultiClipTest {

    private fun meta(
        name: String,
        durationMs: Long,
        width: Int = 1080,
        height: Int = 1920,
        rotation: Int = 0,
        fps: Float = 30f,
    ) = VideoMetadata(
        uriString = "content://media/$name",
        displayName = "$name.mp4",
        durationMs = durationMs,
        width = width,
        height = height,
        rotationDegrees = rotation,
        frameRate = fps,
        mimeType = "video/mp4",
    )

    @Test
    fun insertSingleTwoAndFiveClips_calculatesUnifiedProjectDuration() {
        val single = ClipManagementEngine.insertClips(
            existing = emptyList(),
            newClips = listOf(meta("A", 10_000L) to "thumb_a.jpg"),
            mode = ClipInsertMode.AT_END,
            selectedIndex = 0,
            playheadMs = 0L,
        )
        assertEquals(1, single.segments.size)
        assertEquals(10_000L, TimelineEngine.totalTimelineDurationMs(single.segments))

        val two = ClipManagementEngine.insertClips(
            existing = single.segments,
            newClips = listOf(meta("B", 15_000L) to "thumb_b.jpg"),
            mode = ClipInsertMode.AT_END,
            selectedIndex = 0,
            playheadMs = 0L,
        )
        assertEquals(2, two.segments.size)
        assertEquals(25_000L, TimelineEngine.totalTimelineDurationMs(two.segments))

        val five = ClipManagementEngine.insertClips(
            existing = two.segments,
            newClips = listOf(
                meta("C", 20_000L) to null,
                meta("D", 5_000L) to null,
                meta("E", 8_000L) to null,
            ),
            mode = ClipInsertMode.AT_END,
            selectedIndex = 1,
            playheadMs = 0L,
        )
        assertEquals(5, five.segments.size)
        assertEquals(58_000L, TimelineEngine.totalTimelineDurationMs(five.segments))
        assertEquals(listOf(0, 1, 2, 3, 4), five.segments.map { it.orderIndex })
    }

    @Test
    fun insertAfterSelectedClip_insertsInExactOrder() {
        val base = ClipManagementEngine.insertClips(
            existing = emptyList(),
            newClips = listOf(
                meta("A", 10_000L) to null,
                meta("C", 20_000L) to null,
            ),
            mode = ClipInsertMode.AT_END,
            selectedIndex = 0,
            playheadMs = 0L,
        ).segments

        val result = ClipManagementEngine.insertClips(
            existing = base,
            newClips = listOf(meta("B", 15_000L) to null),
            mode = ClipInsertMode.AFTER_SELECTED,
            selectedIndex = 0,
            playheadMs = 0L,
        )
        assertEquals(
            listOf("content://media/A", "content://media/B", "content://media/C"),
            result.segments.map { it.sourceUri },
        )
        assertEquals(1, result.firstInsertedIndex)
        assertEquals(10_000L, result.focusTimelinePositionMs)
    }

    @Test
    fun insertAtPlayhead_autoSplitsUnderlyingClipAndPreservesMetadata() {
        val base = listOf(
            ClipManagementEngine.createSegmentFromMetadata(
                meta("A", 10_000L, width = 1920, height = 1080, rotation = 90),
                thumbnailPath = "t_a.jpg",
                orderIndex = 0,
            )
        )
        val result = ClipManagementEngine.insertClips(
            existing = base,
            newClips = listOf(meta("B", 4_000L, width = 1080, height = 1920) to "t_b.jpg"),
            mode = ClipInsertMode.AT_PLAYHEAD,
            selectedIndex = 0,
            playheadMs = 4_000L,
        )
        assertEquals(3, result.segments.size)
        assertEquals(4_000L, result.segments[0].durationMs)
        assertEquals("content://media/B", result.segments[1].sourceUri)
        assertEquals(4_000L, result.segments[1].durationMs)
        assertEquals("content://media/A", result.segments[2].sourceUri)
        assertEquals(4_000L, result.segments[2].startMs)
        assertEquals(10_000L, result.segments[2].endMs)
        assertEquals(90, result.segments[2].rotationDegrees)
        assertEquals("t_a.jpg", result.segments[2].thumbnailPath)
        assertEquals(14_000L, TimelineEngine.totalTimelineDurationMs(result.segments))
    }

    @Test
    fun duplicateMoveReplaceAndDeleteClips_keepTimelineConsistent() {
        val base = ClipManagementEngine.insertClips(
            existing = emptyList(),
            newClips = listOf(
                meta("A", 5_000L) to null,
                meta("B", 8_000L) to null,
                meta("C", 12_000L) to null,
            ),
            mode = ClipInsertMode.AT_END,
            selectedIndex = 0,
            playheadMs = 0L,
        ).segments

        // Duplicate clip B without duplicating source URI
        val (duped, dupIdx) = ClipManagementEngine.duplicateClip(base, 1)
        assertEquals(4, duped.size)
        assertEquals(2, dupIdx)
        assertEquals(duped[1].sourceUri, duped[2].sourceUri)
        assertNotEquals(duped[1].id, duped[2].id)

        // Move clip C to index 0
        val (moved, movedIdx) = ClipManagementEngine.moveClip(duped, 3, 0)
        assertEquals(0, movedIdx)
        assertEquals("content://media/C", moved.first().sourceUri)

        // Move left/right bounds
        val (movedRight, rightIdx) = ClipManagementEngine.moveClipRight(moved, 0)
        assertEquals(1, rightIdx)
        assertEquals("content://media/C", movedRight[1].sourceUri)

        // Replace clip 1 in-place
        val replaced = ClipManagementEngine.replaceClip(
            segments = movedRight,
            clipIndex = 1,
            newMetadata = meta("D", 7_000L, width = 720, height = 1280),
            thumbnailPath = "t_d.jpg",
        )
        assertEquals("content://media/D", replaced[1].sourceUri)
        assertEquals(7_000L, replaced[1].durationMs)

        // Delete clip 0 and verify remaining clips shift seamlessly
        val deleted = SplitEngine.deleteSegment(replaced, 0)
        assertTrue(deleted is SplitEngine.DeleteResult.Success)
        val afterDelete = (deleted as SplitEngine.DeleteResult.Success).segments
        assertEquals(3, afterDelete.size)
        assertEquals(0, afterDelete.first().orderIndex)
        assertEquals(23_000L, TimelineEngine.totalTimelineDurationMs(afterDelete))
    }

    @Test
    fun trimClipTwoIndependently_usesClipOwnDurationAndUpdatesTotal() {
        val base = listOf(
            ClipManagementEngine.createSegmentFromMetadata(meta("A", 10_000L), null, 0),
            ClipManagementEngine.createSegmentFromMetadata(meta("B", 20_000L), null, 1),
        )
        val trimResult = TrimEngine.trimSegment(
            segments = base,
            segmentIndex = 1,
            newStartMs = 2_000L,
            newEndMs = 17_000L,
            sourceDurationMs = 10_000L, // Intentionally clip A's shorter duration!
        )
        assertTrue(trimResult is TrimEngine.TrimResult.Success)
        val updated = (trimResult as TrimEngine.TrimResult.Success).segments
        assertEquals(10_000L, updated[0].durationMs)
        assertEquals(15_000L, updated[1].durationMs)
        assertEquals(25_000L, TimelineEngine.totalTimelineDurationMs(updated))

        val reset = TrimEngine.resetClipTrim(updated, 1, fallbackDurationMs = 10_000L)
        assertEquals(0L, reset[1].startMs)
        assertEquals(20_000L, reset[1].endMs)
        assertEquals(30_000L, TimelineEngine.totalTimelineDurationMs(reset))
    }

    @Test
    fun splitSegment_preservesAllPerClipMetadataOnRightHalf() {
        val base = listOf(
            ClipManagementEngine.createSegmentFromMetadata(
                meta("ClipA", 12_000L, width = 1080, height = 1920, rotation = 270, fps = 60f),
                thumbnailPath = "cover_a.jpg",
                orderIndex = 0,
            )
        )
        val split = SplitEngine.splitAtTimelinePosition(base, timelinePlayheadMs = 5_000L)
        assertTrue(split is SplitEngine.SplitResult.Success)
        val right = (split as SplitEngine.SplitResult.Success).segments[1]
        assertEquals("content://media/ClipA", right.sourceUri)
        assertEquals(12_000L, right.sourceDurationMs)
        assertEquals(1080, right.width)
        assertEquals(1920, right.height)
        assertEquals(270, right.rotationDegrees)
        assertEquals(60f, right.frameRate)
        assertEquals("cover_a.jpg", right.thumbnailPath)
        assertEquals(5_000L, right.startMs)
        assertEquals(12_000L, right.endMs)
    }

    @Test
    fun seekAcrossClipsAndProjectWideTextVisibility_alignsOnUnifiedTimeline() {
        val clips = listOf(
            ClipManagementEngine.createSegmentFromMetadata(meta("A", 10_000L), null, 0),
            ClipManagementEngine.createSegmentFromMetadata(meta("B", 15_000L), null, 1),
            ClipManagementEngine.createSegmentFromMetadata(meta("C", 20_000L), null, 2),
        )
        assertEquals(45_000L, TimelineEngine.totalTimelineDurationMs(clips))

        val seekClip3 = TimelineEngine.mapTimelineToSource(clips, 30_000L)!!
        assertEquals(2, seekClip3.segmentIndex)
        assertEquals(5_000L, seekClip3.sourcePositionMs)

        val textOnClipB = TextOverlayItem(
            text = "Hello Clip B",
            startMs = 12_000L,
            endMs = 16_000L,
        )
        assertTrue(TextOverlayEngine.visibleOverlaysAt(listOf(textOnClipB), 10_000L).isEmpty())
        assertEquals(1, TextOverlayEngine.visibleOverlaysAt(listOf(textOnClipB), 12_000L).size)
        assertEquals(1, TextOverlayEngine.visibleOverlaysAt(listOf(textOnClipB), 15_500L).size)
        assertEquals(1, TextOverlayEngine.visibleOverlaysAt(listOf(textOnClipB), 16_000L).size)
        assertTrue(TextOverlayEngine.visibleOverlaysAt(listOf(textOnClipB), 16_001L).isEmpty())
    }

    @Test
    fun exportResolutionPresets_resolveEvenDimensionsCappedAt1920() {
        assertEquals(1080 to 1920, ExportResolutionPreset.FHD_1080P_PORTRAIT.resolveDimensions(1280, 720))
        assertEquals(1280 to 720, ExportResolutionPreset.HD_720P_LANDSCAPE.resolveDimensions(1080, 1920))
        assertEquals(1080 to 1080, ExportResolutionPreset.SQUARE_1080.resolveDimensions(1920, 1080))
        val capped = ExportResolutionPreset.MATCH_FIRST.resolveDimensions(3840, 2160)
        assertEquals(1920, capped.first)
        assertEquals(1080, capped.second)
    }
}
