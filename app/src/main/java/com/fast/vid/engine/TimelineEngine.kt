package com.fast.vid.engine

import com.fast.vid.model.VideoSegment
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * Pure timeline calculation engine.
 * Maps accurately between real segment milliseconds and horizontal timeline coordinates.
 */
object TimelineEngine {

    const val MIN_ZOOM = 0.5f
    const val MAX_ZOOM = 4.0f
    const val DEFAULT_ZOOM = 1.0f
    const val BASE_DP_PER_SECOND = 56f

    /** Represents a segment's exact span along the unified timeline axis. */
    data class SegmentRange(
        val segment: VideoSegment,
        val index: Int,
        val timelineStartMs: Long,
        val timelineEndMs: Long,
    ) {
        val durationMs: Long
            get() = (timelineEndMs - timelineStartMs).coerceAtLeast(0L)
    }

    /** Resolved mapping from a timeline timestamp back into the original video source timestamp. */
    data class SourceMapping(
        val segmentIndex: Int,
        val segment: VideoSegment,
        val sourcePositionMs: Long,
        val timelinePositionMs: Long,
    )

    fun clampZoom(zoom: Float): Float = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)

    fun zoomIn(currentZoom: Float): Float = clampZoom(
        when {
            currentZoom < 1.0f -> 1.0f
            currentZoom < 1.5f -> 1.5f
            currentZoom < 2.0f -> 2.0f
            currentZoom < 3.0f -> 3.0f
            else -> MAX_ZOOM
        },
    )

    fun zoomOut(currentZoom: Float): Float = clampZoom(
        when {
            currentZoom > 3.0f -> 3.0f
            currentZoom > 2.0f -> 2.0f
            currentZoom > 1.5f -> 1.5f
            currentZoom > 1.0f -> 1.0f
            else -> MIN_ZOOM
        },
    )

    fun dpPerSecond(zoom: Float): Float = BASE_DP_PER_SECOND * clampZoom(zoom)

    fun msToPx(durationMs: Long, pxPerSecond: Float): Float {
        if (durationMs <= 0L || pxPerSecond <= 0f) return 0f
        return (durationMs / 1000f) * pxPerSecond
    }

    fun pxToMs(px: Float, pxPerSecond: Float): Long {
        if (px <= 0f || pxPerSecond <= 0f) return 0L
        return ((px / pxPerSecond) * 1000f).roundToLong()
    }

    fun totalTimelineDurationMs(segments: List<VideoSegment>): Long {
        return segments.sumOf { it.durationMs }
    }

    fun clampPlayhead(playheadMs: Long, totalDurationMs: Long): Long {
        return playheadMs.coerceIn(0L, max(0L, totalDurationMs))
    }

    /**
     * Computes contiguous timeline ranges for all segments in playback order.
     */
    fun buildSegmentRanges(segments: List<VideoSegment>): List<SegmentRange> {
        var cursor = 0L
        return segments.sortedBy { it.orderIndex }.mapIndexed { idx, segment ->
            val start = cursor
            val end = cursor + segment.durationMs
            cursor = end
            SegmentRange(
                segment = segment,
                index = idx,
                timelineStartMs = start,
                timelineEndMs = end,
            )
        }
    }

    /**
     * Resolves a unified timeline position (ms) to the corresponding source video position (ms).
     */
    fun mapTimelineToSource(
        segments: List<VideoSegment>,
        timelinePositionMs: Long,
    ): SourceMapping? {
        val ranges = buildSegmentRanges(segments)
        if (ranges.isEmpty()) return null
        val total = ranges.last().timelineEndMs
        val clamped = clampPlayhead(timelinePositionMs, total)

        val matched = ranges.firstOrNull { range ->
            clamped >= range.timelineStartMs && clamped < range.timelineEndMs
        } ?: ranges.last()

        val offsetInSegment = (clamped - matched.timelineStartMs)
            .coerceIn(0L, matched.durationMs)
        val sourcePos = (matched.segment.startMs + offsetInSegment)
            .coerceIn(matched.segment.startMs, matched.segment.endMs)

        return SourceMapping(
            segmentIndex = matched.index,
            segment = matched.segment,
            sourcePositionMs = sourcePos,
            timelinePositionMs = clamped,
        )
    }

    /**
     * Resolves a source video position inside a specific segment back to unified timeline time.
     */
    fun mapSourceToTimeline(
        segments: List<VideoSegment>,
        segmentIndex: Int,
        sourcePositionMs: Long,
    ): Long {
        val ranges = buildSegmentRanges(segments)
        val range = ranges.getOrNull(segmentIndex) ?: return 0L
        val clampedSource = sourcePositionMs.coerceIn(range.segment.startMs, range.segment.endMs)
        return range.timelineStartMs + (clampedSource - range.segment.startMs)
    }

    /**
     * Returns the index of the segment containing the given timeline position.
     */
    fun segmentIndexAtPlayhead(
        segments: List<VideoSegment>,
        timelinePositionMs: Long,
    ): Int {
        return mapTimelineToSource(segments, timelinePositionMs)?.segmentIndex ?: 0
    }

    /**
     * Calculates a clean major tick interval (in ms) so ruler labels never collide.
     */
    fun calculateMajorTickIntervalMs(pxPerSecond: Float, minSpacingPx: Float = 96f): Long {
        val candidatesMs = longArrayOf(
            500L, 1_000L, 2_000L, 5_000L, 10_000L, 15_000L, 30_000L, 60_000L, 120_000L, 300_000L
        )
        for (candidate in candidatesMs) {
            if (msToPx(candidate, pxPerSecond) >= minSpacingPx) {
                return candidate
            }
        }
        return 600_000L
    }
}
