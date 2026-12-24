package com.fast.vid

import com.fast.vid.engine.SplitEngine
import com.fast.vid.engine.TimelineEngine
import com.fast.vid.engine.TrimEngine
import com.fast.vid.model.TimeFormatter
import com.fast.vid.model.VideoSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FastVidEnginesTest {

    @Test
    fun `timeline ms to px and back round-trip accurately`() {
        val pxPerSec = 56f
        val px = TimelineEngine.msToPx(2_500L, pxPerSec)
        assertEquals(140f, px, 0.01f)
        val ms = TimelineEngine.pxToMs(px, pxPerSec)
        assertEquals(2_500L, ms)
    }

    @Test
    fun `timeline maps unified playhead across split and trimmed segments`() {
        val segments = listOf(
            VideoSegment(id = "a", orderIndex = 0, startMs = 1_000L, endMs = 4_000L), // 3s
            VideoSegment(id = "b", orderIndex = 1, startMs = 7_000L, endMs = 12_000L), // 5s
        )
        assertEquals(8_000L, TimelineEngine.totalTimelineDurationMs(segments))

        val first = TimelineEngine.mapTimelineToSource(segments, 1_500L)
        assertNotNull(first)
        assertEquals(0, first!!.segmentIndex)
        assertEquals(2_500L, first.sourcePositionMs)

        val second = TimelineEngine.mapTimelineToSource(segments, 4_500L)
        assertNotNull(second)
        assertEquals(1, second!!.segmentIndex)
        assertEquals(8_500L, second.sourcePositionMs)

        val backToTimeline = TimelineEngine.mapSourceToTimeline(segments, segmentIndex = 1, sourcePositionMs = 8_500L)
        assertEquals(4_500L, backToTimeline)
    }

    @Test
    fun `trim engine enforces source bounds and minimum duration`() {
        val initial = listOf(VideoSegment(id = "s1", orderIndex = 0, startMs = 0L, endMs = 10_000L))

        val valid = TrimEngine.trimSegment(initial, 0, 2_000L, 7_500L, 10_000L)
        assertTrue(valid is TrimEngine.TrimResult.Success)
        val success = valid as TrimEngine.TrimResult.Success
        assertEquals(2_000L, success.segments[0].startMs)
        assertEquals(7_500L, success.segments[0].endMs)
        assertEquals(5_500L, TrimEngine.trimmedOutputDurationMs(success.segments))

        // Attempt collapsing start past end -> clamped to keep 500ms min duration
        val clamped = TrimEngine.trimSegmentStart(success.segments, 0, 10_000L, 10_000L)
        assertTrue(clamped is TrimEngine.TrimResult.Success)
        val clampedSeg = (clamped as TrimEngine.TrimResult.Success).segments[0]
        assertEquals(TrimEngine.MIN_SEGMENT_DURATION_MS, clampedSeg.durationMs)
    }

    @Test
    fun `split engine creates two contiguous non-duplicated segments`() {
        val initial = listOf(VideoSegment(id = "s1", orderIndex = 0, startMs = 1_000L, endMs = 9_000L))

        assertFalse(SplitEngine.canSplitAt(initial, 200L))
        assertTrue(SplitEngine.canSplitAt(initial, 4_000L))

        val split = SplitEngine.splitAtTimelinePosition(initial, 4_000L)
        assertTrue(split is SplitEngine.SplitResult.Success)
        val result = split as SplitEngine.SplitResult.Success
        assertEquals(2, result.segments.size)
        assertEquals(1_000L, result.segments[0].startMs)
        assertEquals(5_000L, result.segments[0].endMs)
        assertEquals(5_000L, result.segments[1].startMs)
        assertEquals(9_000L, result.segments[1].endMs)
        assertEquals(1, result.createdRightSegmentIndex)
        assertEquals(8_000L, TimelineEngine.totalTimelineDurationMs(result.segments))
    }

    @Test
    fun `split engine delete prevents removing last remaining clip`() {
        val single = listOf(VideoSegment(id = "only", orderIndex = 0, startMs = 0L, endMs = 5_000L))
        assertTrue(SplitEngine.deleteSegment(single, 0) is SplitEngine.DeleteResult.Error)

        val pair = listOf(
            VideoSegment(id = "a", orderIndex = 0, startMs = 0L, endMs = 3_000L),
            VideoSegment(id = "b", orderIndex = 1, startMs = 3_000L, endMs = 8_000L),
        )
        val deleted = SplitEngine.deleteSegment(pair, 0)
        assertTrue(deleted is SplitEngine.DeleteResult.Success)
        val ok = deleted as SplitEngine.DeleteResult.Success
        assertEquals(1, ok.segments.size)
        assertEquals("b", ok.segments[0].id)
        assertEquals(0, ok.segments[0].orderIndex)
    }

    @Test
    fun `time formatter displays mmss precise and millis accurately`() {
        assertEquals("01:05", TimeFormatter.formatMmSs(65_432L))
        assertEquals("01:05.4", TimeFormatter.formatPrecise(65_432L))
        assertEquals("01:05.432", TimeFormatter.formatMillis(65_432L))
        assertEquals("30", TimeFormatter.formatFps(30.0f))
        assertEquals("29.9", TimeFormatter.formatFps(29.94f))
    }
}
